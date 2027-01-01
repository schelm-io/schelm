#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

evidence="$RUNNER_TEMP/schelm-regression"
args=(--console=plain "-Dmaven.repo.local=$evidence/maven-local"
    "-PreferenceBranch=$SCHELM_ENGINE_REFERENCE_BRANCH")
if [[ ${1:-} == probe ]]; then
    args+=(--max-workers=2)
    qualified_version=$(sed -n 's/^engine=//p' "$evidence/product-versions.txt")
    [[ -n "$qualified_version" && "$(./gradlew "${args[@]}" -q :printVersion)" == "$qualified_version" ]]
fi
/usr/bin/time -p ./gradlew "${args[@]}" -PschelmCoverage=true \
    "-PschelmPluginCoverageData=$evidence/gradle-plugin" \
    "-PschelmKlumCliCoverageData=$evidence/klum-cli-standalone.exec" \
    :engineCoverage 2>&1 | tee "$evidence/coverage-report.log"
if [[ ${1:-} == probe ]]; then
    if grep -Ei 'Execution data for class .* does not match|Classes in bundle .* do not match' "$evidence/coverage-report.log"; then
        exit 1
    fi
    core=$(find "$GRADLE_USER_HOME/caches/modules-2/files-2.1/org.jacoco/org.jacoco.core/0.8.16" \
        -name 'org.jacoco.core-0.8.16.jar')
    [[ -f "$core" ]]
    {
        java --class-path "$core" qualification/CheckProbeCoverage.java \
            "$evidence/maven-local/io/schelm/klum-cli/$qualified_version/klum-cli-$qualified_version.jar" \
            "$evidence/klum-cli-standalone.exec"
        java --class-path "$core" qualification/CheckProbeCoverage.java \
            "$evidence/maven-local/io/schelm/schelm-gradle-plugin/$qualified_version/schelm-gradle-plugin-$qualified_version.jar" \
            "$evidence/gradle-plugin/"plugin-coverage-*.exec
    } > "$evidence/coverage-class-ids.txt"
fi
reports=(build/reports/jacoco/engineCoverage/*.xml)
wc -c "${reports[@]}"
mkdir "$evidence/engine-coverage"
cp "${reports[@]}" "$evidence/engine-coverage/"
