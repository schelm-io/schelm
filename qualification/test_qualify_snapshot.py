# SPDX-License-Identifier: Apache-2.0
"""Focused controls for qualification snapshot import and fail-closed join."""

from argparse import Namespace
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


def load(name):
    path = Path(__file__).with_name(f'{name}.py')
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


snapshot = load('qualify-snapshot')
evidence = load('qualify-probe-evidence')


class SnapshotTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        self.source = self.roots('source')
        self.identity = {'sources': {name: {'sha': name, 'tree': 'tree', 'branch': 'main'}
                                     for name in ('engine', 'manifests')}, 'event': {'GITHUB_REF': 'refs/heads/main'}}
        self.version = {'engine': '1.0', 'manifests': '2.0'}
        for name, files in snapshot.required_paths('1.0', '2.0').items():
            for path in files:
                if path in ('maven-local', 'caches/modules-2', 'modules/cli/build/install/schelm'):
                    (self.source[name] / path).mkdir(parents=True)
                else:
                    self.write(name, path, 'original')
        archive = self.source['engine'] / 'modules/cli/build/distributions/schelm-1.0.tar.gz'
        cli_jar = self.source['engine'] / 'modules/cli/build/libs/schelm-cli.jar'
        package = self.write('evidence', 'maven-local/example/package-1.0.zip', 'original package')
        self.write('evidence', 'cli-distribution/archive-binding.json', json.dumps({
            'version': '1.0', 'archive': {'name': archive.name, 'sha256': snapshot.sha(archive)},
            'containedJar': {'sha256': snapshot.sha(cli_jar)}, 'packages': {package.name: snapshot.sha(package)},
        }))
        self.write('evidence', 'source-revisions.txt', 'engine\nmanifests\n')
        self.write('evidence', 'product-versions.txt',
                   'engine=1.0\nmanifests=2.0\nmanifests_compile_engine=1.0\nengine_tree=tree\nmanifests_tree=tree\n'
                   'engine_reference_branch=main\nmanifests_reference_branch=main\n')
        for path in snapshot.publication_paths(self.version):
            self.write('evidence', path, 'original publication')
        base = 'maven-local/io/schelm/schelm-manifests-base/2.0/schelm-manifests-base-2.0'
        self.write('evidence', base + '.pom',
                   '<project xmlns="http://maven.apache.org/POM/4.0.0"><dependencies><dependency>'
                   '<groupId>io.schelm</groupId><artifactId>schelm-target-support</artifactId>'
                   '<version>1.0</version></dependency></dependencies></project>')
        self.write('evidence', base + '.module', json.dumps({'variants': [{'dependencies': [
            {'group': 'io.schelm', 'module': 'schelm-target-support', 'version': {'requires': '1.0'}}
        ]}]}))
        self.write('engine', 'gradle/wrapper/gradle-wrapper.properties', 'distributionUrl=https://example.test/gradle-bin.zip\n')
        self.write('gradle', 'wrapper/dists/gradle-bin/unpacked', 'wrapper')
        self.write('gradle', 'gradle.properties', 'must stay local')
        self.write('gradle', 'caches/modules-2/modules-2.lock', 'cache lock')
        junit = self.write('manifests', 'library/build/test-results/test/TEST-example.xml', '<testsuite/>')
        self.write('evidence', 'junit-directories.txt', f'{junit.parent}\n{self.root}/removed-schema-producer/build/test-results/test\n')
        cli = self.source['engine'] / 'modules/cli/build/install/schelm'
        cli = cli / 'bin/schelm'
        cli.parent.mkdir(parents=True)
        cli.write_text('fixture launcher')
        cli.chmod(0o751)
        (cli.parent / 'alias').symlink_to('schelm')
        self.args = Namespace(archive=self.root / 'product.tgz', manifest=self.root / 'manifest.json', upstream=None)
        with patch.object(snapshot, 'ROOT', self.source['engine']):
            self.args.digest = snapshot.pack(self.args, self.source, self.identity)

    def roots(self, prefix):
        base = self.root / prefix
        base.mkdir()
        return {name: base / name for name in ('engine', 'manifests', 'evidence', 'gradle')}

    def write(self, name, path, content):
        path = self.source[name] / path
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content)
        return path

    def test_import_preserves_mode_link_bytes_and_rebases_junit(self):
        first, second = self.roots('first'), self.roots('second')
        for roots in (first, second):
            snapshot.restore(self.args, roots, self.identity)
        launcher = first['engine'] / 'modules/cli/build/install/schelm/bin/schelm'
        self.assertEqual(0o751, launcher.stat().st_mode & 0o777)
        self.assertEqual(Path('schelm'), launcher.with_name('alias').readlink())
        self.assertEqual('fixture launcher', launcher.read_text())
        self.assertFalse((first['gradle'] / 'gradle.properties').exists())
        self.assertFalse((first['gradle'] / 'caches/modules-2/modules-2.lock').exists())
        destinations = (first['evidence'] / 'junit-directories.txt').read_text().splitlines()
        self.assertEqual([str(first['manifests'] / 'library/build/test-results/test')], destinations)
        path = Path(next(snapshot.publication_paths(self.version)))
        (first['evidence'] / path).write_text('mutated')
        self.assertEqual('original publication', (second['evidence'] / path).read_text())

    def test_rejects_missing_or_corrupt_archive(self):
        self.args.archive.write_bytes(self.args.archive.read_bytes() + b'mutation')
        with self.assertRaisesRegex(ValueError, 'Snapshot SHA-256 mismatch'):
            snapshot.restore(self.args, self.roots('corrupt'), self.identity)
        self.args.archive.unlink()
        with self.assertRaises(FileNotFoundError):
            snapshot.restore(self.args, self.roots('missing'), self.identity)

    def test_requires_both_original_standard_application_archives(self):
        examples = 'examples/standard-applications'
        paths = {
            f'{examples}/{name}/build/distributions/{name}-package-0.1.0-SNAPSHOT.zip'
            for name in ('api-service', 'sync-service')
        }
        manifest = json.loads(self.args.manifest.read_text())
        self.assertTrue({f'engine/{path}' for path in paths} <= manifest['files'].keys())
        for path in sorted(paths):
            with self.subTest(path=path):
                artifact = self.source['engine'] / path
                contents = artifact.read_bytes()
                artifact.unlink()
                try:
                    with self.assertRaisesRegex(ValueError, 'Missing product stage file'):
                        snapshot.validate_products(self.source, self.version)
                finally:
                    artifact.write_bytes(contents)

    def test_rejects_source_or_version_mismatch(self):
        with self.assertRaisesRegex(ValueError, 'source, ref or event mismatch'):
            snapshot.restore(self.args, self.roots('wrong-source'), {**self.identity, 'event': {}})
        manifest = json.loads(self.args.manifest.read_text())
        manifest['versions']['engine'] = '8.0'
        self.args.manifest.write_text(json.dumps(manifest))
        self.args.digest = f'{snapshot.sha(self.args.archive)}:{snapshot.sha(self.args.manifest)}'
        with self.assertRaisesRegex(ValueError, 'Snapshot GAV mismatch'):
            snapshot.restore(self.args, self.roots('wrong-version'), self.identity)


class JoinTest(unittest.TestCase):
    def test_rejects_failed_cancelled_or_missing_lane(self):
        lane = 'independentOperations'
        outcome = {'status': 0, 'gradleStopStatus': 0, 'phases': [{'status': 0, 'log': 'independent-operations.log'}]}
        report = {'interruptedBy': None, 'lanes': {lane: outcome}}
        evidence.validate_summary(lane, report)
        for modification, message in (
            ({'lanes': {lane: {**outcome, 'status': 5}}}, 'failed'),
            ({'interruptedBy': 15}, 'interrupted'),
            ({'lanes': {}}, 'missing or unexpected lanes'),
        ):
            with self.subTest(message=message), self.assertRaisesRegex(ValueError, message):
                evidence.validate_summary(lane, report | modification)
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(FileNotFoundError):
                evidence.join(Path(directory), 'snapshot')


if __name__ == '__main__':
    unittest.main()
