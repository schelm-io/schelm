#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Transfer the finished product stage for the separate-runner qualification probe."""

import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import subprocess
import tarfile
import tempfile
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
FIXTURES = (
    'examples/keycloak/keycloak-package/build/distributions/keycloak-package-0.1.0-SNAPSHOT.zip',
    'examples/keycloak/keycloak-operator-package/build/distributions/keycloak-operator-package-0.1.0-SNAPSHOT.zip',
    'examples/reference-operator/build/distributions/ops-package-0.1.0-SNAPSHOT.zip',
    'examples/standard-applications/api-service/build/distributions/api-service-package-0.1.0-SNAPSHOT.zip',
    'examples/standard-applications/sync-service/build/distributions/sync-service-package-0.1.0-SNAPSHOT.zip',
    'integration/fixtures/kafka-access/application-package/build/distributions/neutral-source-package-0.1.0-SNAPSHOT.zip',
)
VERSION = re.compile(r'[a-zA-Z0-9][a-zA-Z0-9.+-]*')
EVENT_KEYS = ('GITHUB_REPOSITORY', 'GITHUB_EVENT_NAME', 'GITHUB_SHA', 'GITHUB_REF',
              'GITHUB_HEAD_REF', 'GITHUB_BASE_REF', 'GITHUB_RUN_ID')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def git(path, *args):
    return subprocess.check_output(['git', '-C', path, *args], text=True).strip()


def context(engine, manifests):
    sources = {}
    for name, checkout in (('engine', engine), ('manifests', manifests)):
        branch = os.environ[f'SCHELM_{name.upper()}_REFERENCE_BRANCH']
        sources[name] = {
            'sha': git(checkout, 'rev-parse', 'HEAD'),
            'tree': git(checkout, 'rev-parse', 'HEAD^{tree}'),
            'branch': branch,
            'branch_tip': git(checkout, 'rev-parse', f'refs/heads/{branch}'),
            'main': git(checkout, 'rev-parse', 'refs/heads/main'),
        }
        require(not git(checkout, 'status', '--porcelain', '--untracked-files=no'),
                f'{name} has changes to tracked files')
    event = {key: os.environ.get(key, '') for key in EVENT_KEYS}
    if event['GITHUB_EVENT_NAME'] == 'pull_request':
        pull = json.loads(Path(os.environ['GITHUB_EVENT_PATH']).read_text())['pull_request']
        event['base_sha'] = pull['base']['sha']
        event['head_sha'] = pull['head']['sha']
        require(git(engine, 'show', '-s', '--format=%P', 'HEAD').split() ==
                [event['base_sha'], event['head_sha']], 'Unexpected GitHub synthetic merge parents')
    require(not event['GITHUB_SHA'] or event['GITHUB_SHA'] == sources['engine']['sha'],
            'Engine checkout differs from the original event SHA')
    return {'sources': sources, 'event': event,
            'manifests_ref': os.environ.get('MANIFESTS_REF', 'refs/heads/main')}


def read_versions(evidence, identity):
    values = dict(line.split('=', 1) for line in (evidence / 'product-versions.txt').read_text().splitlines())
    for name in ('engine', 'manifests'):
        require(VERSION.fullmatch(values[name]), f'Invalid {name} version')
        require(values[f'{name}_tree'] == identity['sources'][name]['tree'] and
                values[f'{name}_reference_branch'] == identity['sources'][name]['branch'],
                f'{name} product receipt differs from admitted source')
    require(values['manifests_compile_engine'] == values['engine'], 'Manifests compile version mismatch')
    require((evidence / 'source-revisions.txt').read_text().splitlines() ==
            [identity['sources'][name]['sha'] for name in ('engine', 'manifests')], 'Source receipt mismatch')
    return {key: values[key] for key in ('engine', 'manifests')}


def required_paths(engine_version, manifests_version):
    cli = 'modules/cli/build'
    return {
        'engine': [f'{cli}/distributions/schelm-{engine_version}.tar.gz', f'{cli}/install/schelm',
                   f'{cli}/libs/schelm-cli.jar', *FIXTURES],
        'evidence': ['maven-local', 'source-revisions.txt', 'product-versions.txt',
                     'cli-distribution.log', 'cli-distribution/archive-binding.json', 'jacocoagent.jar', 'klum-cli-standalone.exec',
                     'test-time.txt', 'java.txt', 'package-descriptors.json', 'yaml-models.json'],
        'gradle': ['caches/modules-2'],
    }


def publication_paths(versions):
    for artifact, version in (
        ('schelm-api', versions['engine']), ('schelm-gradle-plugin', versions['engine']),
        ('klum-cli', versions['engine']),
        *((f'schelm-manifests-{module}', versions['manifests'])
          for module in ('base', 'kubernetes', 'strimzi')),
    ):
        yield f'maven-local/io/schelm/{artifact}/{version}/{artifact}-{version}.jar'


def validate_products(roots, versions):
    engine_version, manifests_version = versions['engine'], versions['manifests']
    for name, relatives in required_paths(engine_version, manifests_version).items():
        for relative in relatives:
            path = roots[name] / relative
            require(path.exists() and (path.is_dir() or path.stat().st_size), f'Missing product stage file {path}')
    evidence = roots['evidence']
    for relative in publication_paths(versions):
        require((evidence / relative).is_file(), f'Missing admitted Maven publication {relative}')
    receipt = json.loads((evidence / 'cli-distribution/archive-binding.json').read_text())
    cli = roots['engine'] / 'modules/cli/build'
    archive_name = f'schelm-{engine_version}.tar.gz'
    require(receipt['version'] == engine_version and receipt['archive']['name'] == archive_name and
            receipt['archive']['sha256'] == sha(cli / 'distributions' / archive_name) and
            receipt['containedJar']['sha256'] == sha(cli / 'libs/schelm-cli.jar'),
            'Distribution receipt does not identify the staged CLI')
    require(receipt['packages'], 'Distribution receipt lacks the original Packages')
    for name, digest in receipt['packages'].items():
        candidates = list((evidence / 'maven-local').rglob(name))
        require(len(candidates) == 1 and sha(candidates[0]) == digest, f'Distribution Package mismatch for {name}')
    base = evidence / f'maven-local/io/schelm/schelm-manifests-base/{manifests_version}'
    pom = ET.parse(base / f'schelm-manifests-base-{manifests_version}.pom').getroot()
    namespace = {'m': 'http://maven.apache.org/POM/4.0.0'}
    support = [item.findtext('m:version', namespaces=namespace)
               for item in pom.findall('./m:dependencies/m:dependency', namespace)
               if item.findtext('m:groupId', namespaces=namespace) == 'io.schelm'
               and item.findtext('m:artifactId', namespaces=namespace) == 'schelm-target-support']
    require(support == [engine_version], 'Manifests POM compile version mismatch')
    metadata = json.loads((base / f'schelm-manifests-base-{manifests_version}.module').read_text())
    dependencies = [item['version'].get('requires') for variant in metadata['variants']
                    for item in variant.get('dependencies', [])
                    if item['group'] == 'io.schelm' and item['module'] == 'schelm-target-support']
    require(dependencies and set(dependencies) == {engine_version}, 'Manifests module compile version mismatch')


def safe_name(name):
    parts = PurePosixPath(name).parts
    require(parts and not name.startswith('/') and '..' not in parts and name == '/'.join(parts),
            f'Invalid snapshot member {name!r}')
    return parts


def describe(path, name):
    mode = stat.S_IMODE(path.lstat().st_mode)
    require(mode & 0o7000 == 0, f'Special mode on {name}')
    if path.is_symlink():
        target = os.readlink(path)
        # Snapshot products use relative links. Keep links within their own root.
        require(not target.startswith('/'), f'Absolute symlink {name}')
        resolved = Path(os.path.normpath(str(Path(name).parent / target)))
        require(resolved.parts and resolved.parts[0] == safe_name(name)[0], f'Escaping symlink {name}')
        return {'mode': mode, 'link': target}
    if path.is_dir():
        return {'mode': mode, 'directory': True}
    require(path.is_file(), f'Unexpected file type on {name}')
    return {'mode': mode, 'sha256': sha(path)}


def collect(paths, root, source, relative):
    file = source / relative
    name = f'{root}/{relative}'
    if root == 'gradle' and (file.suffix in ('.lock', '.lck') or file.name == 'gc.properties'):
        return
    require(file.exists() or file.is_symlink(), f'Missing product stage file {file}')
    paths[name] = file
    if file.is_dir() and not file.is_symlink():
        for path in sorted(file.iterdir()):
            collect(paths, root, source, path.relative_to(source).as_posix())


def pack(args, roots, identity):
    started = time.monotonic()
    evidence = roots['evidence']
    versions = read_versions(evidence, identity)
    validate_products(roots, versions)
    selections = required_paths(versions['engine'], versions['manifests'])
    selections['evidence'] += [p.name for p in evidence.glob('*.log')]
    if args.upstream:
        shutil.copytree(args.upstream, evidence / 'keycloak-upstream')
        selections['evidence'].append('keycloak-upstream')
    for group in ('modules/*', 'tooling/*', 'libraries/*', 'examples/keycloak/deployment-contract'):
        for module in ROOT.glob(group):
            for output in ('classes', 'jacoco'):
                path = module / 'build' / output
                if path.is_dir():
                    selections['engine'].append(path.relative_to(ROOT).as_posix())
    junit = []
    for line in sorted(set((evidence / 'junit-directories.txt').read_text().splitlines())):
        path = Path(line).resolve()
        if not any(path.glob('TEST-*.xml')):
            continue  # Selected NO-SOURCE tasks and removed disposable producers have no XML.
        for name in ('engine', 'manifests'):
            if path.is_relative_to(roots[name]):
                relative = path.relative_to(roots[name]).as_posix()
                break
        else:
            raise ValueError(f'JUnit output outside the admitted checkouts: {path}')
        selections.setdefault(name, []).append(relative)
        junit.append(f'{name}/{relative}')
    require(junit, 'No JUnit output')
    distribution = next(line.rsplit('/', 1)[-1].removesuffix('.zip') for line in
                        (ROOT / 'gradle/wrapper/gradle-wrapper.properties').read_text().splitlines()
                        if line.startswith('distributionUrl='))
    selections['gradle'].append(f'wrapper/dists/{distribution}')
    paths = {}
    for name, relatives in selections.items():
        for relative in relatives:
            collect(paths, name, roots[name], relative)
    manifest = {'identity': identity, 'producerAttempt': os.environ.get('GITHUB_RUN_ATTEMPT'),
                'versions': versions, 'junit': junit, 'files': {}}
    with tarfile.open(args.archive, 'x:gz', compresslevel=1) as archive:
        for name, path in paths.items():
            entry = manifest['files'][name] = describe(path, name)
            info = archive.gettarinfo(str(path), arcname=name)
            info.uid = info.gid = 0
            info.uname = info.gname = ''
            # Store each regular file independently and preserve symbolic links.
            if info.islnk():
                info.type = tarfile.REGTYPE
                info.linkname = ''
                info.size = path.stat().st_size
            with path.open('rb') if info.isfile() else open(os.devnull, 'rb') as stream:
                archive.addfile(info, stream)
    args.manifest.write_text(json.dumps(manifest, indent=2) + '\n')
    digest = f'{sha(args.archive)}:{sha(args.manifest)}'
    print(f'Packed {len(paths)} entries, {args.archive.stat().st_size} bytes, '
          f'{time.monotonic() - started:.3f}s including SHA-256: {digest}')
    return digest


def restore(args, roots, identity):
    started = time.monotonic()
    require(f'{sha(args.archive)}:{sha(args.manifest)}' == args.digest, 'Snapshot SHA-256 mismatch')
    manifest = json.loads(args.manifest.read_text())
    require(manifest['identity'] == identity, 'Snapshot source, ref or event mismatch')
    files = manifest['files']
    verify_seconds = time.monotonic() - started
    with tempfile.TemporaryDirectory(dir=roots['evidence'].parent) as temporary:
        temporary = Path(temporary)
        with tarfile.open(args.archive, 'r:gz') as archive:
            seen = set()
            for info in archive:
                root, *relative = safe_name(info.name)
                require(root in roots and relative and info.name in files and info.name not in seen,
                        f'Unexpected or duplicate archive member {info.name}')
                entry = files[info.name]
                require(info.mode == entry['mode'], f'Mode mismatch on {info.name}')
                require(not any('link' in files.get(str(parent), {})
                                for parent in PurePosixPath(info.name).parents),
                        f'Snapshot member under a symlink: {info.name}')
                require((info.isfile() and 'sha256' in entry) or (info.isdir() and entry.get('directory')) or
                        (info.issym() and info.linkname == entry.get('link')),
                        f'Type or link mismatch on {info.name}')
                archive.extract(info, temporary, filter='fully_trusted')
                require(describe(temporary / info.name, info.name) == entry, f'Content mismatch on {info.name}')
                seen.add(info.name)
            require(seen == files.keys(), 'Snapshot has missing members')
        require(read_versions(temporary / 'evidence', identity) == manifest['versions'], 'Snapshot GAV mismatch')
        validate_products({name: temporary / name for name in roots}, manifest['versions'])
        for name, root in roots.items():
            if (temporary / name).is_dir():
                for path in (temporary / name).rglob('*'):
                    target = root / path.relative_to(temporary / name)
                    require(not target.is_symlink() and (not target.exists() or
                            (target.is_dir() and path.is_dir() and not path.is_symlink())),
                            f'Restore would overwrite {target}')
                shutil.copytree(temporary / name, root, dirs_exist_ok=True, symlinks=True)
    (roots['evidence'] / 'junit-directories.txt').write_text(''.join(
        str(roots[name] / relative) + '\n' for name, relative in
        (entry.split('/', 1) for entry in manifest['junit'])))
    print(f'Snapshot verified in {verify_seconds:.3f}s; extracted, checked and installed in '
          f'{time.monotonic() - started - verify_seconds:.3f}s')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=('pack', 'restore'))
    parser.add_argument('archive', type=Path)
    parser.add_argument('manifest', type=Path)
    parser.add_argument('evidence', type=Path)
    parser.add_argument('manifests', type=Path)
    parser.add_argument('gradle', type=Path)
    parser.add_argument('--digest')
    parser.add_argument('--upstream', type=Path)
    args = parser.parse_args()
    roots = dict(engine=ROOT, manifests=args.manifests.resolve(),
                 evidence=args.evidence.resolve(), gradle=args.gradle.resolve())
    identity = context(roots['engine'], roots['manifests'])
    if args.action == 'pack':
        digest = pack(args, roots, identity)
        if output := os.environ.get('GITHUB_OUTPUT'):
            with open(output, 'a') as stream:
                print(f'digest={digest}', file=stream)
    else:
        restore(args, roots, identity)


if __name__ == '__main__':
    main()
