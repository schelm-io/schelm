#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
manifests="${SCHELM_MANIFESTS_DIR:?Select the pinned manifests checkout}"
mkdir "${1:?Supply a new evidence directory}"
evidence="$(cd "$1" && pwd)"
repository="$evidence/maven-local"
cd "$root"

printf 'Engine '; git rev-parse HEAD
printf 'Manifests '; git -C "$manifests" rev-parse HEAD
printf 'Logical CPUs '; nproc
"$JAVA_HOME/bin/java" -version
build() {
    local directory="$1"
    shift
    "$directory/gradlew" -p "$directory" --console=plain --max-workers=2 \
        "-Dmaven.repo.local=$repository" "$@"
}

# Keep the normal independent producer and publication boundaries for the CLI inputs.
build "$root" publishToMavenLocal :schelm-cli:shadowJar
build "$manifests" :schelm-manifests-kubernetes-strimzi:publishToMavenLocal
for producer in libraries/reference-supplier examples/reference-operator \
    examples/standard-applications examples/order examples/worker; do
    build "$root/$producer" publishToMavenLocal
done
build "$root" --offline :schelm-cli:testClasses :schelm-cli:diagnosticFixtureJar \
    :schelm-cli:prepareGitOpsFixtures :schelm-cli:prepareFixtureRepository

subject_hashes() {
    sha256sum modules/cli/build/libs/schelm-cli.jar modules/cli/build/libs/diagnostic-fixtures.jar
    find modules/cli/build/gitops modules/cli/build/fixture-repository -type f -print0 \
        | sort -z | xargs -0 sha256sum
}
subject_hashes > "$evidence/subjects.sha256"
cat > "$evidence/forks.init.gradle" <<'GROOVY'
gradle.projectsEvaluated {
    rootProject.project(':schelm-cli').tasks.named('publishedPackageTest', Test) {
        maxParallelForks = Integer.parseInt(System.getProperty('schelm.profiling.forks'))
    }
}
GROOVY

for sample in A1:1 B1:2 B2:2 A2:1; do
    label="${sample%:*}"
    workers="${sample#*:}"
    mkdir "$evidence/$label"
    /usr/bin/time -p "$root/gradlew" --offline --console=plain --max-workers=2 \
        "-Dmaven.repo.local=$repository" -I "$evidence/forks.init.gradle" \
        "-Dschelm.profiling.forks=$workers" :schelm-cli:publishedPackageTest --rerun \
        --tests io.schelm.cli.DeclaredInputJourneySpec \
        --tests io.schelm.cli.ModelDiagnosticsExecutableSpec \
        2>&1 | tee "$evidence/$label/gradle.log"
    cp modules/cli/build/test-results/publishedPackageTest/TEST-*.xml "$evidence/$label/"
    subject_hashes > "$evidence/$label/subjects.sha256"
    cmp "$evidence/subjects.sha256" "$evidence/$label/subjects.sha256"
done

python3 - "$evidence" <<'PY'
import hashlib
import re
import statistics
import sys
import xml.etree.ElementTree as ET
from datetime import datetime
from pathlib import Path

evidence = Path(sys.argv[1])
expected = {'io.schelm.cli.DeclaredInputJourneySpec': 29,
            'io.schelm.cli.ModelDiagnosticsExecutableSpec': 67}
reference = None
wall = {}
for label in ('A1', 'B1', 'B2', 'A2'):
    sample = evidence / label
    suites = [ET.parse(path).getroot() for path in sorted(sample.glob('TEST-*.xml'))]
    assert {suite.attrib['name']: int(suite.attrib['tests']) for suite in suites} == expected
    assert all(suite.attrib[key] == '0' for suite in suites for key in ('failures', 'errors', 'skipped'))
    cases = sorted((case.attrib['classname'], case.attrib['name'])
                   for suite in suites for case in suite.findall('testcase'))
    assert len(cases) == sum(expected.values())
    if reference is None:
        reference = cases
    assert cases == reference, label
    starts = sorted((datetime.fromisoformat(s.attrib['timestamp']), float(s.attrib['time'])) for s in suites)
    overlap = starts[0][1] - (starts[1][0] - starts[0][0]).total_seconds()
    assert (overlap > 1) == label.startswith('B'), (label, overlap)
    wall[label] = float(re.search(r'^real (\S+)$', (sample / 'gradle.log').read_text(), re.M)[1])
    print(f'{label} wall={wall[label]:.2f}s overlap={max(0, overlap):.3f}s '
          f'tests={len(cases)} per-class={[float(s.attrib["time"]) for s in suites]}')
one = statistics.mean(wall[key] for key in ('A1', 'A2'))
two = statistics.mean(wall[key] for key in ('B1', 'B2'))
print(f'case-names-sha256={hashlib.sha256(repr(reference).encode()).hexdigest()}')
print(f'Matched Linux CLI test workers: one={one:.2f}s two={two:.2f}s '
      f'delta={one-two:.2f}s reduction={(one-two)/one:.1%}')
print('Finished CLI JAR, diagnostic JAR and prepared Package inputs matched across all four samples.')
PY
