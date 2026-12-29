#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
consumer="$root/qualification/klum-cli-consumer"
repository="${1:?Supply the isolated Maven repository}"
version="${ORG_GRADLE_PROJECT_schelmEngineVersion:?Select the exact Engine version}"
shift

klum_cli() {
    local build="$1"
    shift
    "$root/gradlew" -p "$build" --console=plain \
        "-Dmaven.repo.local=$repository" "-PklumCliRepository=$repository" "-PklumCliVersion=$version" "$@"
}

klum_cli "$consumer/schema" clean check publishToMavenLocal "$@"
klum_cli "$consumer" clean check "$@"

if [[ -n "${SCHELM_COVERAGE_AGENT:-}" ]]; then
    destination="${SCHELM_KLUM_CLI_COVERAGE_FILE:-}"
    data="$consumer/build/jacoco/standalone.exec"
    # The ordinary check above has already established functional behavior in its own JVM.
    if [[ -n "$destination" ]] && klum_cli "$consumer" verifyLogging "-PklumCliCoverageAgent=$SCHELM_COVERAGE_AGENT" "$@" &&
        test -s "$data" && cp "$data" "$destination"; then
        echo "Finished KlumCLI standalone coverage: $(wc -c < "$destination") bytes"
    else
        echo '::warning::The instrumented KlumCLI logging probe did not produce coverage. The ordinary probe passed.'
    fi
fi
