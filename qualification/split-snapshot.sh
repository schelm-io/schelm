#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

workspace="${GITHUB_WORKSPACE:?}"
temp="${RUNNER_TEMP:?}"
evidence="$temp/schelm-regression"
archive="$temp/qualification-inputs/product.tar.gz"
engine="$workspace/engine"
manifests="$workspace/manifests"

receipt() {
    sed -n "s/^$1=//p" "$evidence/product-versions.txt"
}

event_context() {
    printf '%s\n' "$GITHUB_REPOSITORY" "$GITHUB_RUN_ID" "$GITHUB_EVENT_NAME" "$GITHUB_SHA" "$GITHUB_REF" "$MANIFESTS_REF"
}

admit_products() {
    cmp "$evidence/qualification-context.txt" <(event_context)
    cmp "$evidence/source-revisions.txt" <(
        git -C "$engine" rev-parse HEAD
        git -C "$manifests" rev-parse HEAD
    )
    [[ "$(receipt engine_tree)" == "$(git -C "$engine" rev-parse 'HEAD^{tree}')" ]]
    [[ "$(receipt manifests_tree)" == "$(git -C "$manifests" rev-parse 'HEAD^{tree}')" ]]
    [[ "$(receipt engine_reference_branch)" == "$SCHELM_ENGINE_REFERENCE_BRANCH" ]]
    [[ "$(receipt manifests_reference_branch)" == "$SCHELM_MANIFESTS_REFERENCE_BRANCH" ]]
    [[ "$(receipt manifests_compile_engine)" == "$(receipt engine)" ]]
    [[ "$(receipt engine)" =~ ^[[:alnum:]][[:alnum:].+-]*$ ]]
    [[ "$(receipt manifests)" =~ ^[[:alnum:]][[:alnum:].+-]*$ ]]
    git -C "$engine" diff --exit-code HEAD
    git -C "$manifests" diff --exit-code HEAD
}

verify_version() {
    local checkout="$1" reference="$2" expected="$3" actual
    actual=$(GRADLE_USER_HOME="$temp/qualification-gradle" "$checkout/gradlew" -p "$checkout" \
        --console=plain --max-workers=2 "-Dmaven.repo.local=$evidence/maven-local" \
        "-PreferenceBranch=$reference" -q :printVersion)
    if [[ "$actual" != "$expected" ]]; then
        printf 'Wrong product version for %s: expected %s, got %s\n' "$checkout" "$expected" "$actual" >&2
        return 1
    fi
}

case "${1:-}" in
    pack)
        mkdir "$temp/qualification-inputs"
        event_context > "$evidence/qualification-context.txt"
        admit_products
        paths=(
            "engine/modules/cli/build/distributions/schelm-$(receipt engine).tar.gz"
            engine/modules/cli/build/install/schelm
            engine/modules/cli/build/libs/schelm-cli.jar
            engine/examples/keycloak/keycloak-package/build/distributions/keycloak-package-0.1.0-SNAPSHOT.zip
            engine/examples/keycloak/keycloak-operator-package/build/distributions/keycloak-operations-package-0.1.0-SNAPSHOT.zip
            engine/examples/reference-operator/build/distributions/ops-package-0.1.0-SNAPSHOT.zip
            engine/examples/standard-applications/api-service/build/distributions/api-service-package-0.1.0-SNAPSHOT.zip
            engine/examples/standard-applications/records-api/build/distributions/records-api-package-0.1.0-SNAPSHOT.zip
            engine/examples/standard-applications/records-store/build/distributions/records-store-package-0.1.0-SNAPSHOT.zip
            engine/examples/standard-applications/records-mock/build/distributions/records-mock-package-0.1.0-SNAPSHOT.zip
            engine/examples/standard-applications/sync-service/build/distributions/sync-service-package-0.1.0-SNAPSHOT.zip
            engine/integration/fixtures/kafka-access/application-package/build/distributions/neutral-source-package-0.1.0-SNAPSHOT.zip
        )
        shopt -s nullglob
        for output in "$engine"/{modules/*,tooling/*,libraries/*,examples/keycloak/deployment-contract}/build/{classes,jacoco}; do
            [[ ! -d "$output" ]] || paths+=("${output#"$workspace/"}")
        done
        test -s "$evidence/junit-directories.txt"
        while IFS= read -r directory; do
            reports=("$directory"/TEST-*.xml)
            (( ${#reports[@]} )) || continue
            case "$directory" in
                "$engine"/*|"$manifests"/*) paths+=("${directory#"$workspace/"}") ;;
                *) echo "Unexpected JUnit directory: $directory" >&2; exit 1 ;;
            esac
        done < <(sort -u "$evidence/junit-directories.txt")
        wrapper=$(sed -n 's|^distributionUrl=.*/\(.*\)\.zip$|\1|p' "$engine/gradle/wrapper/gradle-wrapper.properties")
        [[ -n "$wrapper" ]]
        for file in "$evidence"/{test-time.txt,schelm-artifact-sha256.txt,cli-distribution/archive-binding.json}; do
            test -s "$file"
        done
        # Functional inputs and receipts are required. Coverage witnesses are present only when collected.
        evidence_paths=(keycloak-upstream
            schelm-regression/{maven-local,qualification-context.txt,source-revisions.txt,product-versions.txt,test-time.txt,schelm-artifact-sha256.txt,cli-distribution/archive-binding.json})
        for file in jacocoagent.jar klum-cli-standalone.exec; do
            if [[ -r "$evidence/$file" && -s "$evidence/$file" ]]; then
                evidence_paths+=("schelm-regression/$file")
            fi
        done

        /usr/bin/time -p tar --exclude='*.lock' --exclude='*.lck' --exclude=gc.properties -czf "$archive" \
            -C "$workspace" "${paths[@]}" \
            -C "$temp" "${evidence_paths[@]}" \
            -C "${GRADLE_USER_HOME:-$HOME/.gradle}" caches/modules-2 "wrapper/dists/$wrapper"
        wc -c "$archive"
        digest=$(sha256sum "$archive")
        printf 'sha256=%s\n' "${digest%% *}" | tee -a "$GITHUB_OUTPUT"
        ;;
    restore)
        [[ "${SNAPSHOT_SHA256:-}" =~ ^[0-9a-f]{64}$ ]]
        printf '%s  %s\n' "$SNAPSHOT_SHA256" "$archive" | /usr/bin/time -p sha256sum -c -
        for relative in schelm-regression keycloak-upstream wrapper caches; do
            test ! -e "$workspace/$relative"
        done
        test ! -e "$evidence"
        mkdir "$temp/qualification-gradle"
        /usr/bin/time -p tar -xzf "$archive" -C "$workspace"
        mv "$workspace"/{schelm-regression,keycloak-upstream} "$temp/"
        mv "$workspace"/{caches,wrapper} "$temp/qualification-gradle/"
        admit_products
        engine_version=$(receipt engine)
        manifests_version=$(receipt manifests)
        verify_version "$engine" "$SCHELM_ENGINE_REFERENCE_BRANCH" "$engine_version"
        verify_version "$manifests" "$SCHELM_MANIFESTS_REFERENCE_BRANCH" "$manifests_version"
        {
            printf 'GRADLE_USER_HOME=%s/qualification-gradle\n' "$temp"
            printf 'SCHELM_MANIFESTS_DIR=%s\n' "$manifests"
            printf 'ORG_GRADLE_PROJECT_schelmEngineVersion=%s\n' "$engine_version"
            printf 'ORG_GRADLE_PROJECT_schelmManifestsVersion=%s\n' "$manifests_version"
        } >> "$GITHUB_ENV"
        ;;
    *)
        echo "Usage: $0 pack|restore" >&2
        exit 2
        ;;
esac
