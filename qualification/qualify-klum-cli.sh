#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
consumer="$root/qualification/klum-cli-consumer"
repository="${1:?Supply the isolated Maven repository}"
version="${ORG_GRADLE_PROJECT_schelmEngineVersion:?Select the exact Engine version}"
shift

replay="$(mktemp -d)"
trap 'rm -rf -- "$replay"' EXIT

klum_cli() {
    local build="$1"
    shift
    "$root/gradlew" -p "$build" --console=plain \
        "-Dmaven.repo.local=$repository" "-PklumCliRepository=$repository" "-PklumCliVersion=$version" "$@"
}

# Compile from a disposable producer. Remove its actual source paths before
# running the installed application, keeping the checked-in fixture intact.
producer="$replay/qualification/klum-cli-consumer/schema"
mkdir -p "$producer" "$replay/gradle"
cp "$root/gradle/dependency-locking.gradle" "$replay/gradle/"
cp "$consumer/schema/"{build.gradle,settings.gradle,gradle.lockfile,buildscript-gradle.lockfile} "$producer/"
cp -R "$consumer/schema/src" "$producer/"
klum_cli "$producer" clean check publishToMavenLocal "$@"
rm -r -- "$producer"

klum_cli "$consumer" clean check "$@"

distribution="$replay/word-tool"
cp -R "$consumer/build/install/word-tool" "$distribution"
library="klum-cli-$version.jar"
cmp "$repository/io/schelm/klum-cli/$version/$library" "$distribution/lib/$library"
cmp "$repository/example/echo/echo-schema/1/echo-schema-1.jar" "$distribution/lib/echo-schema-1.jar"
cmp "$consumer/build/libs/klum-cli-consumer.jar" "$distribution/lib/klum-cli-consumer.jar"
mkdir "$replay/help"
(
    cd "$replay/help"
    test ! -e "$producer"
    for command in inspect verify audit; do
        if ! "$distribution/bin/word-tool" "$command" --help > "$command.stdout" 2> "$command.stderr" ||
            test -s "$command.stderr"; then
            cat "$command.stderr" >&2
            exit 1
        fi
        printf 'Finished word-tool %s --help returned 0 with empty stderr\n' "$command"
    done
    cmp inspect.stdout verify.stdout
    grep -Fq 'Usage: word-tool inspect ' inspect.stdout
    grep -Fq 'Inspect a target interactively.' inspect.stdout
    grep -Fq 'Select the target to inspect.' inspect.stdout
    grep -Fq 'Audit a target for compliance.' audit.stdout
    echo 'Finished word-tool help passed after removal of the isolated Schema producer'
)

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
