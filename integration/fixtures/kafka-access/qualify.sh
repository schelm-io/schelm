#!/usr/bin/env bash
set -euo pipefail
if [[ $# -ne 2 ]]; then
    echo "Usage: $0 <schelm-cli.jar> <new-output-directory>" >&2
    exit 2
fi
project="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cli="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
mkdir "$2"
output="$(cd "$2" && pwd)"
checkout="$output/checkout"
cp -R "$project/gitops" "$checkout"
mkdir "$checkout/packages"
cp "$project/application-package/build/distributions/neutral-source-package-0.1.0-SNAPSHOT.zip" "$checkout/packages/"
cp "$project/../../../examples/reference-operator/build/distributions/ops-package-0.1.0-SNAPSHOT.zip" "$checkout/packages/"
java="${JAVA_HOME:?Select Java 21}/bin/java"
"$java" -jar "$cli" resolve "$checkout" -e test
"$java" -jar "$cli" resolve --checkout "$checkout" --operations default -e prod --write-lock
"$java" -jar "$cli" resolve "$checkout" -e prod --write-lock
"$java" -jar "$cli" schemas "$checkout" -e test
for environment in test prod; do
    "$java" -jar "$cli" render "$checkout" --environment "$environment" > "$output/$environment.yaml"
done
"${SCHELM_TARGETS_PYTHON:-python3}" "$project/check.py" "$output" "$cli"
"${SCHELM_TARGETS_PYTHON:-python3}" "${SCHELM_MANIFESTS_DIR:?Select the pinned manifests checkout}/qualification/validate-originals.py" \
    --kafka-access-journey "$output"
