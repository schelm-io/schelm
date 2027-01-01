#!/usr/bin/env bash
set -euo pipefail

fresh_cache=false
product_stage_only=false
if [[ "${1:-}" == --product-stage-only ]]; then
    product_stage_only=true
    shift
elif [[ "${1:-}" == --fresh-cache ]]; then
    fresh_cache=true
    shift
fi
if [[ $# -ne 3 ]]; then
    echo "Usage: $0 [--fresh-cache|--product-stage-only] <new-output-directory> <verified-keycloak-upstream> <manifests-checkout>" >&2
    exit 2
fi
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
upstream="$(cd "$2" && pwd)"
SCHELM_MANIFESTS_DIR="$(cd "$3" && pwd)"
export SCHELM_MANIFESTS_DIR
export SCHELM_TARGETS_PYTHON="${SCHELM_TARGETS_PYTHON:-python3}"
if ! "$SCHELM_TARGETS_PYTHON" -c 'import yaml, jsonschema'; then
    echo 'Use SCHELM_TARGETS_PYTHON with qualification/yaml-validation-requirements.txt installed' >&2
    exit 2
fi
command -v kubeconform >/dev/null
command -v openssl >/dev/null
for checkout in "$root" "$SCHELM_MANIFESTS_DIR"; do
    git -C "$checkout" diff --exit-code HEAD -- ':(glob)**/buildscript-gradle.lockfile'
done
mkdir "$1"
evidence="$(cd "$1" && pwd)"
# Regression runs keep the caller's Gradle cache; Schelm publications are always isolated.
export GRADLE_OPTS="${GRADLE_OPTS:-} -Dmaven.repo.local=$evidence/maven-local"
if [[ "$fresh_cache" == true ]]; then
    export GRADLE_USER_HOME="$evidence/gradle-user-home"
    export GRADLE_OPTS="$GRADLE_OPTS -Dschelm.baseline.evidence=$evidence/resolution -Dorg.gradle.logging.level=info"
fi
test -n "${JAVA_HOME:?Select Java 21}"
"$JAVA_HOME/bin/java" -version > "$evidence/java.txt" 2>&1
(cd "$root/qualification/maven-consumer" && ./mvnw --version) 2>&1 | tee "$evidence/maven.txt"
cd "$root"
{
    git -C "$root" rev-parse HEAD
    git -C "$SCHELM_MANIFESTS_DIR" rev-parse HEAD
} > "$evidence/source-revisions.txt"
if [[ "$fresh_cache" == true ]]; then
    git rev-parse HEAD > "$evidence/source-revision.txt"
    git diff --binary HEAD > "$evidence/source.patch"
    git ls-files -z | xargs -0 shasum -a 256 > "$evidence/source-sha256.txt"
    (cd "$SCHELM_MANIFESTS_DIR" && git ls-files -z | xargs -0 shasum -a 256) > "$evidence/manifests-source-sha256.txt"
fi

# Only the repository's own Wrapper and Takt determine its product version.
read_version() {
    local checkout="$1"
    local reference_branch="$2"
    "$checkout/gradlew" -p "$checkout" --console=plain -q \
        ${reference_branch:+"-PreferenceBranch=$reference_branch"} :printVersion
}
engine_version=$(read_version "$root" "${SCHELM_ENGINE_REFERENCE_BRANCH:-}")
manifests_version=$(read_version "$SCHELM_MANIFESTS_DIR" "${SCHELM_MANIFESTS_REFERENCE_BRANCH:-}")
export ORG_GRADLE_PROJECT_schelmEngineVersion="$engine_version"
export ORG_GRADLE_PROJECT_schelmManifestsVersion="$manifests_version"
{
    printf 'engine=%s\n' "$engine_version"
    printf 'manifests=%s\n' "$manifests_version"
    printf 'manifests_compile_engine=%s\n' "$engine_version"
    printf 'engine_tree=%s\n' "$(git -C "$root" rev-parse 'HEAD^{tree}')"
    printf 'manifests_tree=%s\n' "$(git -C "$SCHELM_MANIFESTS_DIR" rev-parse 'HEAD^{tree}')"
    printf 'engine_reference_branch=%s\n' "${SCHELM_ENGINE_REFERENCE_BRANCH:-$(git -C "$root" branch --show-current)}"
    printf 'manifests_reference_branch=%s\n' "${SCHELM_MANIFESTS_REFERENCE_BRANCH:-$(git -C "$SCHELM_MANIFESTS_DIR" branch --show-current)}"
} | tee "$evidence/product-versions.txt"

# Retain dependency identities even when a real gate fails. Do not retry a gate.
retain_artifacts() {
    if [[ "$fresh_cache" == true && -d "$GRADLE_USER_HOME/caches/modules-2/files-2.1" ]]; then
        find "$GRADLE_USER_HOME/caches/modules-2/files-2.1" -type f -exec shasum -a 256 {} + \
            | sort > "$evidence/public-artifact-sha256.txt"
    fi
    if [[ -d "$evidence/maven-local" ]]; then
        find "$evidence/maven-local" -type f -exec shasum -a 256 {} + \
            | sort > "$evidence/schelm-artifact-sha256.txt"
    fi
    if [[ -d "$evidence/independent-operations-maven" ]]; then
        find "$evidence/independent-operations-maven" -type f -exec shasum -a 256 {} + \
            | sort > "$evidence/independent-operations-artifact-sha256.txt"
    fi
    if [[ "$fresh_cache" == true && -d "$evidence/independent-operations-gradle/caches/modules-2/files-2.1" ]]; then
        find "$evidence/independent-operations-gradle/caches/modules-2/files-2.1" -type f -exec shasum -a 256 {} + \
            | sort > "$evidence/independent-operations-public-artifact-sha256.txt"
    fi
}
trap retain_artifacts EXIT

"$SCHELM_TARGETS_PYTHON" -m unittest discover -s qualification/security -p 'test_*.py' \
    2>&1 | tee "$evidence/security-regression.log"

"$SCHELM_TARGETS_PYTHON" -m unittest discover -s qualification -p 'test_qualify_tails.py' \
    2>&1 | tee "$evidence/tail-orchestration-regression.log"

# Keep the preflighted agent outside the Engine build directory that the boundary runner cleans.
if [[ "$product_stage_only" == true ]]; then
    "$SCHELM_TARGETS_PYTHON" -m unittest discover -s qualification -p 'test_qualify_snapshot.py' \
        2>&1 | tee "$evidence/snapshot-regression.log"
fi

coverage_agent=
if [[ "${ORG_GRADLE_PROJECT_schelmCoverage:-}" == true ]]; then
    agent="$root/build/jacoco/qualification-agent/jacocoagent.jar"
    if {
        ./gradlew --console=plain ${SCHELM_ENGINE_REFERENCE_BRANCH:+"-PreferenceBranch=$SCHELM_ENGINE_REFERENCE_BRANCH"} :prepareQualificationCoverageAgent &&
            test -s "$agent" &&
            cp "$agent" "$evidence/jacocoagent.jar" &&
            "$JAVA_HOME/bin/java" "-javaagent:$evidence/jacocoagent.jar=output=none" -version
    } 2>&1 | tee "$evidence/coverage-agent.log"; then
        coverage_agent="$evidence/jacocoagent.jar"
    else
        echo '::warning::JaCoCo agent unavailable. Finished KlumCLI and published Gradle producer coverage will be incomplete.'
    fi
fi
SCHELM_COVERAGE_AGENT="$coverage_agent" SCHELM_KLUM_CLI_COVERAGE_FILE="$evidence/klum-cli-standalone.exec" \
bash qualification/artifact-boundaries.sh "$evidence/maven-local" "$evidence/projection" \
    -I "$root/qualification/groovy-baseline.gradle" \
    "-Dschelm.junit.directories=$evidence/junit-directories.txt" \
    2>&1 | tee "$evidence/boundaries.log"

(
    TIMEFORMAT='Projection binding elapsed: %3R seconds'
    time "$SCHELM_TARGETS_PYTHON" integration/projection/binding/verify.py \
        "$evidence/maven-local" "$evidence/projection-binding"
) 2>&1 | tee "$evidence/projection-binding.log"

"$SCHELM_TARGETS_PYTHON" qualification/validate-raw-data.py \
    2>&1 | tee "$evidence/raw-data-schema.log"

"$SCHELM_TARGETS_PYTHON" qualification/validate-package-descriptors.py \
    --output "$evidence/package-descriptors.json" 2>&1 | tee "$evidence/package-descriptors.log"

for model in environment-model order-model worker-model; do
    build="$root/examples/gitops/$model"
    "$build/gradlew" -p "$build" prepareModelAuthoring --offline --console=plain \
        2>&1 | tee "$evidence/authoring-$model.log"
done
"$SCHELM_TARGETS_PYTHON" qualification/validate-yaml-models.py \
    --output "$evidence/yaml-models.json" 2>&1 | tee "$evidence/yaml-models.log"
cli="$root/modules/cli/build/libs/schelm-cli.jar"
"$SCHELM_TARGETS_PYTHON" qualification/qualify-cli-distribution.py \
    "$root/modules/cli/build/distributions/schelm-$engine_version.tar.gz" "$cli" \
    "$evidence/maven-local" "$evidence/cli-distribution" \
    2>&1 | tee "$evidence/cli-distribution.log"
if [[ "$product_stage_only" == true ]]; then
    "$SCHELM_TARGETS_PYTHON" qualification/report-test-time.py "$evidence/junit-directories.txt" "$SCHELM_MANIFESTS_DIR" | tee "$evidence/test-time.txt"
    exit 0
fi
"$SCHELM_TARGETS_PYTHON" qualification/qualify-tails.py \
    "$evidence" "$upstream" "$engine_version" "$manifests_version" "$coverage_agent" &
tails_pid=$!
# Bash can be the sole recipient of a runner cancellation signal.
trap 'kill -TERM "$tails_pid" 2>/dev/null || true' INT TERM
tails_status=0
wait "$tails_pid" || tails_status=$?
if (( tails_status > 128 )); then
    wait "$tails_pid" || true
fi
trap - INT TERM
if (( tails_status != 0 )); then
    exit "$tails_status"
fi

"$SCHELM_TARGETS_PYTHON" qualification/report-test-time.py "$evidence/junit-directories.txt" "$SCHELM_MANIFESTS_DIR" | tee "$evidence/test-time.txt"

if [[ "$fresh_cache" == true ]]; then
    shasum -a 256 "$cli" > "$evidence/cli-sha256.txt"
    shasum -a 256 -c "$evidence/source-sha256.txt" > "$evidence/source-comparison.txt"
    (cd "$SCHELM_MANIFESTS_DIR" && shasum -a 256 -c "$evidence/manifests-source-sha256.txt") > "$evidence/manifests-source-comparison.txt"
    echo "Fresh-cache public-dependency qualification passed: $evidence"
else
    echo "Schelm regression checks passed: $evidence"
fi
