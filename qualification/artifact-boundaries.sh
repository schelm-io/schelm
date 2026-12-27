#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
manifests="${SCHELM_MANIFESTS_DIR:?Select the pinned manifests checkout}"
repository="${1:?Supply the isolated Maven repository}"
projection_evidence="${2:?Supply a new absolute projection evidence directory}"
shift 2
engine() {
    "$root/gradlew" -p "$root" --console=plain ${SCHELM_ENGINE_REFERENCE_BRANCH:+"-PreferenceBranch=$SCHELM_ENGINE_REFERENCE_BRANCH"} "$@"
}
build() {
    local directory="$1"
    shift
    "$directory/gradlew" -p "$directory" --console=plain "$@"
}

# Construct engine artifacts, the CLI and all three plugin markers before independent consumption.
engine clean publishToMavenLocal :schelm-cli:shadowDistTar "$@"
"$root/gradlew" -p "$root/qualification/klum-cli-consumer" --console=plain \
    "-PklumCliRepository=$repository" \
    "-PklumCliVersion=${ORG_GRADLE_PROJECT_schelmEngineVersion:?Select the exact Engine version}" \
    clean check "$@"
bash "$root/integration/projection/verify.sh" --published "$repository" "$projection_evidence" "$@"
(
    TIMEFORMAT='Published Maven consumer elapsed: %3R seconds'
    time bash "$root/qualification/check-published-maven.sh" "$repository"
)
build "$manifests" ${SCHELM_MANIFESTS_REFERENCE_BRANCH:+"-PreferenceBranch=$SCHELM_MANIFESTS_REFERENCE_BRANCH"} \
    "-Dmaven.repo.local=$repository" \
    "-PschelmQualificationEngineVersion=${ORG_GRADLE_PROJECT_schelmEngineVersion:?Select the exact Engine version}" \
    clean publishToMavenLocal check "$@"

# Reusable Supplier and fixtures are published before independent Package producers.
build "$root/libraries/reference-supplier" clean check publishToMavenLocal "$@"
build "$root/examples/reference-operator" clean check publishToMavenLocal "$@"
build "$root/examples/standard-applications" clean check publishToMavenLocal "$@"
build "$root/examples/order" clean check publishToMavenLocal "$@"
build "$root/examples/worker" clean check publishToMavenLocal "$@"
build "$root/examples/keycloak" clean check :keycloak-schema:jar :keycloak-package:packageZip :keycloak-operator-package:packageZip "$@"
build "$root/integration/fixtures/kafka-access" clean check "$@"

# Integration includes the production-module tests and the CLI's actual Package inputs.
for model in environment-model order-model worker-model; do
    build "$root/examples/gitops/$model" clean check publishToMavenLocal "$@"
done
build "$root/integration/java-consumers/api" clean run "$@"
build "$root/integration/reference-render" clean check --offline "$@"
for application in order worker; do
    for environment in test prod; do
        build "$root/integration/reference-render" run --args="$application $environment" --offline "$@"
    done
done
engine check :schelm-cli:checkPublishedPackages "$@"
build "$root/integration/java-consumers/runtime" \
    -Dschelm.runtime.orderCheckout="$root/modules/cli/build/gitops/order" clean run "$@"
build "$root/integration/renderer-scope" clean check "$@"
