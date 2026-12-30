#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 3 ]]; then
    printf 'Usage: %s <schelm-cli.jar> <verified-upstream-directory> <new-output-directory>\n' "$0" >&2
    exit 2
fi

project="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cli="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
upstream="$(cd "$2" && pwd)"
mkdir "$3"
output="$(cd "$3" && pwd)"
java="${JAVA_HOME:?Set JAVA_HOME to Java 21}/bin/java"
test -f "$cli"
kubeconform -v
(cd "$upstream" && shasum -a 256 -c "$project/upstream.sha256")

for version in 26.4.7 26.6.4; do
    "$java" --class-path "$cli" "$project/CheckKeycloakManifest.java" schemas \
        "$upstream/$version/keycloaks.k8s.keycloak.org-v1.yml" "$output/schemas/$version"
done

checkout="$output/checkout"
cp -R "$project/gitops" "$checkout"
mkdir "$checkout/packages"
cp "$project/keycloak-package/build/distributions/keycloak-package-0.1.0-SNAPSHOT.zip" "$checkout/packages/"
cp "$project/keycloak-operator-package/build/distributions/keycloak-operator-package-0.1.0-SNAPSHOT.zip" "$checkout/packages/"
"$java" -jar "$cli" resolve "$checkout" -e test
"$java" -jar "$cli" resolve --checkout "$checkout" --operations default -e prod --write-lock
"$java" -jar "$cli" resolve "$checkout" -e prod --write-lock

cd "$output"
validate() {
    local version="$1"
    shift
    kubeconform -summary -schema-location \
        "$output/schemas/$version/{{.Group}}-{{.ResourceKind}}-{{.ResourceAPIVersion}}.json" "$@"
}

for environment in test prod; do
    baseline="26.4.7-$environment.yaml"
    "$java" -jar "$cli" render "$checkout" --environment "$environment" > "$baseline"
    "$java" --class-path "$cli" "$project/CheckKeycloakManifest.java" compare \
        "$project/native/$environment.yaml" "$baseline" "$environment"
    validate 26.4.7 "$project/native/$environment.yaml" "$baseline"
done

# Change the server selection first, while both Environments still select 26.4.7.
application="$checkout/models/application.yaml"
sed 's/26\.4\.7/26.6.4/' "$project/gitops/models/application.yaml" > "$application"
status=0
"$java" -jar "$cli" render "$checkout" --environment test > mismatch.stdout 2> mismatch.stderr || status=$?
test "$status" -eq 5 # MODEL: joint preparation rejects incompatible server and Environment pins
test ! -s mismatch.stdout
# The host projects the source role, never arbitrary validation messages/values.
# The preparer unit test retains the exact incompatible-version validation assertion.
grep -F 'Cannot complete APP_OP_PREPARATION' mismatch.stderr
! grep -F "cannot pair Keycloak" mismatch.stderr

# Switch the declared Operator/CRD pin for both Environments and render again.
for environment in test prod; do
    sed 's/26\.4\.7/26.6.4/' "$project/gitops/models/$environment.yaml" > "$checkout/models/$environment.yaml"
    updated="26.6.4-$environment.yaml"
    "$java" -jar "$cli" render "$checkout" --environment "$environment" > "$updated"
    sed -e 's/v2alpha1/v2beta1/' -e 's/26\.4\.7/26.6.4/' \
        "$project/native/$environment.yaml" > "expected-$updated"
    "$java" --class-path "$cli" "$project/CheckKeycloakManifest.java" compare "expected-$updated" "$updated" "$environment"
    validate 26.6.4 "$updated"
done

# A v2beta1 resource has no served schema in the old CRD.
if validate 26.4.7 26.6.4-test.yaml > old-crd.log 2>&1; then
    printf 'Expected the old CRD to reject v2beta1\n' >&2
    exit 1
fi
grep -F 'could not find schema for Keycloak' old-crd.log

# Exercise an assertion from the new CRD on a resource with a recognized GVK.
sed 's/instances: 1/instances: "one"/' 26.6.4-test.yaml > invalid-instances.yaml
if validate 26.6.4 invalid-instances.yaml > invalid-instances.log 2>&1; then
    printf 'Expected the CRD to reject a string instance count\n' >&2
    exit 1
fi
grep -F '/spec/instances' invalid-instances.log | grep -F 'got string, want integer'

cmp "$project/gitops/models/keycloak-assignments.yaml" "$checkout/models/keycloak-assignments.yaml"
printf 'Keycloak artifact qualification passed. Results are in %s\n' "$output"
