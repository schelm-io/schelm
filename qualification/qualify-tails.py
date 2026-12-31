#!/usr/bin/env python3
"""Run the two qualification tails after the common publication and distribution receipt."""

import argparse
import asyncio
import json
import os
import shlex
import shutil
import signal
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def prepare_operations(evidence, repository):
    """Seed private writable inputs before the producer lane can modify them."""
    started = time.monotonic()
    private_repository = evidence / 'independent-operations-maven'
    shutil.copytree(repository, private_repository)
    source = Path(os.environ.get('GRADLE_USER_HOME') or Path.home() / '.gradle')
    gradle_home = evidence / 'independent-operations-gradle'
    gradle_home.mkdir(mode=0o700)
    # Gradle dependency-cache metadata uses relative paths. Rebuild transforms,
    # daemon registries and project-local state in the isolated lane.
    ignore = shutil.ignore_patterns('*.lock', '*.lck', 'gc.properties')
    wrapper = (ROOT / 'gradle/wrapper/gradle-wrapper.properties').read_text()
    distribution = next(line.rsplit('/', 1)[-1].removesuffix('.zip')
                        for line in wrapper.splitlines() if line.startswith('distributionUrl='))
    for relative in ('caches/modules-2', f'wrapper/dists/{distribution}', 'init.d'):
        if (source / relative).is_dir():
            shutil.copytree(source / relative, gradle_home / relative, ignore=ignore)
    for name in ('gradle.properties', 'init.gradle', 'init.gradle.kts'):
        if (source / name).is_file():
            shutil.copy2(source / name, gradle_home / name)
    elapsed = round(time.monotonic() - started, 3)
    print(f'Independent Operations input copy: {elapsed:.3f}s', flush=True)
    return private_repository, gradle_home, elapsed


def signal_group(process, signum):
    try:
        os.killpg(process.pid, signum)
    except ProcessLookupError:
        pass


async def run_tails(evidence, lanes, sequential, copy_elapsed):
    active = set()
    outcomes = {}
    interrupted = None
    escalation = None
    loop = asyncio.get_running_loop()
    started = time.monotonic()

    def cancel(signum):
        nonlocal interrupted, escalation
        if interrupted is None:
            interrupted = signum
            for process in active:
                signal_group(process, signal.SIGTERM)
            escalation = loop.call_later(3, kill_remaining)

    def kill_remaining():
        for process in active:
            signal_group(process, signal.SIGKILL)

    async def phase(log, command, environment, cleanup=False):
        with log.open('wb') as stream:
            process = await asyncio.create_subprocess_exec(
                *command, cwd=ROOT, env=environment, stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.STDOUT, start_new_session=True,
            )
            active.add(process)
            try:
                if interrupted is not None and not cleanup:
                    signal_group(process, signal.SIGTERM)
                timeout = loop.call_later(3, signal_group, process, signal.SIGKILL) if interrupted else None
                try:
                    while chunk := await process.stdout.read(8192):
                        stream.write(chunk)
                        stream.flush()
                        sys.stdout.buffer.write(chunk)
                        sys.stdout.buffer.flush()
                    return await process.wait()
                finally:
                    if timeout is not None:
                        timeout.cancel()
            except BaseException:
                signal_group(process, signal.SIGKILL)
                await process.communicate()
                raise
            finally:
                if interrupted is not None:
                    # The group may outlive its leader if a child closed the log pipe.
                    signal_group(process, signal.SIGKILL)
                active.remove(process)

    async def lane(name, checks, environment, cleanup=None):
        phases = []
        outcome = outcomes[name] = {'phases': phases}
        started = time.monotonic()
        status = 0
        try:
            for log, command in checks:
                if interrupted is not None:
                    break
                phase_start = time.monotonic()
                status = await phase(evidence / log, command, environment)
                phases.append({'log': log, 'status': status, 'seconds': round(time.monotonic() - phase_start, 3)})
                if status:
                    break
        except OSError as error:
            outcome['error'] = str(error)
            print(f'{name}: {error}', file=sys.stderr, flush=True)
            status = 1
        finally:
            outcome['seconds'] = round(time.monotonic() - started, 3)
            if cleanup is not None:
                # The dedicated registry belongs to this invocation alone.
                try:
                    cleanup_status = await phase(
                        evidence / 'independent-operations-gradle-stop.log', cleanup, environment, cleanup=True,
                    )
                    outcome['gradleStopStatus'] = cleanup_status
                    status = status or cleanup_status
                except OSError as error:
                    outcome['gradleStopError'] = str(error)
                    status = status or 1
        return status or (128 + interrupted if interrupted is not None else 0)

    for signum in (signal.SIGINT, signal.SIGTERM):
        loop.add_signal_handler(signum, cancel, signum)
    try:
        if sequential:
            statuses = [await lane(*definition) for definition in lanes]
        else:
            statuses = await asyncio.gather(*(lane(*definition) for definition in lanes))
    finally:
        if escalation is not None:
            escalation.cancel()
        for signum in (signal.SIGINT, signal.SIGTERM):
            loop.remove_signal_handler(signum)

    for (name, *_), status in zip(lanes, statuses):
        outcomes[name]['status'] = status
    summary = {
        'mode': 'single' if len(lanes) == 1 else 'sequential' if sequential else 'parallel',
        'gradleWorkers': {**{name: 2 for name, *_ in lanes}, 'totalLimit': 2 if sequential else 2 * len(lanes)},
        'copySeconds': copy_elapsed,
        'wallSeconds': round(time.monotonic() - started + copy_elapsed, 3),
        'interruptedBy': interrupted,
        'lanes': outcomes,
    }
    text = json.dumps(summary, indent=2)
    (evidence / 'qualification-tails.json').write_text(text + '\n')
    print(text, flush=True)
    if interrupted is not None:
        return 128 + interrupted
    return next((status if status > 0 else 128 - status for status in statuses if status), 0)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('evidence', type=Path)
    parser.add_argument('upstream', type=Path)
    parser.add_argument('engine')
    parser.add_argument('manifests')
    parser.add_argument('coverage_agent')
    scheduling = parser.add_mutually_exclusive_group()
    scheduling.add_argument('--sequential', action='store_true', help='Run the same two lanes in order for a timing control')
    scheduling.add_argument('--lane', choices=['independentOperations', 'externalProducers'])
    args = parser.parse_args()
    evidence = args.evidence.resolve()
    repository = evidence / 'maven-local'
    python = sys.executable
    java = Path(os.environ['JAVA_HOME']) / 'bin/java'
    cli_build = ROOT / 'modules/cli/build'
    cli = cli_build / 'libs/schelm-cli.jar'

    if args.lane == 'independentOperations':
        # This runner already owns private restored Maven and Gradle directories.
        ops_repository, ops_gradle_home, copy_elapsed = repository, Path(os.environ['GRADLE_USER_HOME']), 0
    elif args.lane is None:
        ops_repository, ops_gradle_home, copy_elapsed = prepare_operations(evidence, repository)
    else:
        ops_repository, ops_gradle_home, copy_elapsed = repository, None, 0
    ops_environment = dict(
        os.environ, GRADLE_USER_HOME=str(ops_gradle_home),
        # setup-gradle records job summaries in the runner's shared temp directory.
        # This lane retains its own Gradle subprocess logs and phase timing.
        GRADLE_ACTIONS_SKIP_BUILD_RESULT_CAPTURE='true',
        GRADLE_OPTS=' '.join(filter(None, (
            os.environ.get('GRADLE_OPTS'),
            shlex.quote(f'-Dmaven.repo.local={ops_repository}'),
            shlex.quote(f'-Dgradle.user.home={ops_gradle_home}'),
        ))),
    )
    external_environment = dict(os.environ, SCHELM_PLUGIN_COVERAGE_AGENT=args.coverage_agent)

    # Each lane starts one Gradle invocation at a time with --max-workers=2.
    # The four worker slots do not include separate CLI or validator processes.
    operations = [
        ('independent-operations.log', [
            python, 'qualification/qualify-independent-operations.py',
            cli_build / f'distributions/schelm-{args.engine}.tar.gz', ops_repository,
            evidence / 'independent-operations', args.engine, args.manifests,
            '--thin-cli', cli_build / 'install/schelm/bin/schelm',
        ]),
    ]
    producer = evidence / 'gradle-plugin/producer'
    external = [
        ('cli-groovy.txt', [java, '-cp', cli, 'groovy.ui.GroovyMain',
                            '-e', "assert GroovySystem.version == '5.1.3'; println GroovySystem.version"]),
        ('gradle-plugin.log', [
            python, 'qualification/qualify-gradle-plugin.py', repository, cli, evidence / 'gradle-plugin',
        ]),
        ('author-testing.log', [
            python, 'qualification/qualify-author-testing.py', repository, evidence / 'author-testing', producer,
        ]),
        ('checkout-inputs.log', [
            python, 'qualification/qualify-checkout-inputs.py', repository, cli, producer, evidence / 'checkout-inputs',
        ]),
        ('promotion.log', [python, 'qualification/qualify-promotion.py', repository, cli, evidence / 'promotion']),
        ('keycloak.log', ['bash', 'examples/keycloak/qualify.sh', cli, args.upstream.resolve(), evidence / 'keycloak']),
        ('kafka-access.log', ['bash', 'integration/fixtures/kafka-access/qualify.sh', cli, evidence / 'kafka-access']),
    ]
    lanes = [
        ('independentOperations', operations, ops_environment, [ROOT / 'gradlew', '--stop']),
        ('externalProducers', external, external_environment),
    ]
    return asyncio.run(run_tails(evidence, [
        lane for lane in lanes if args.lane is None or lane[0] == args.lane
    ], args.sequential, copy_elapsed))


if __name__ == '__main__':
    sys.exit(main())
