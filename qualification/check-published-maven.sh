#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

if [[ $# -ne 1 ]]; then
    echo "Usage: $0 <isolated-maven-repository>" >&2
    exit 2
fi
published="$(cd "$1" && pwd)"
qualification="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
api_poms=("$published"/io/schelm/schelm-api/*/schelm-api-*.pom)
if [[ ${#api_poms[@]} -ne 1 || ! -f "${api_poms[0]}" ]]; then
    echo 'Expected exactly one finished ScHelm API publication' >&2
    exit 2
fi
engine_version="$(basename "$(dirname "${api_poms[0]}")")"
jackson_version="$(awk -F '[:=]' '
    $1 == "com.fasterxml.jackson" && $2 == "jackson-bom" &&
        $4 ~ /(^|,)runtimeClasspath(,|$)/ { print $3 }
' "$qualification/../modules/api/gradle.lockfile")"
if [[ ! "$jackson_version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    echo 'Expected exactly one Jackson BOM version locked for the ScHelm API runtime' >&2
    exit 2
fi
probe="$qualification/maven-consumer"
output="$(mktemp -d)"
trap 'rm -r "$output"' EXIT
repo="$output/repository"
mkdir -p "$repo/io"
# Resolve Maven's public dependencies separately from the retained producer publications.
cp -R "$published/io/schelm" "$repo/io/"
for artifact in schelm-api schelm-runtime schelm-reference-platform-schema; do
    echo "Checking Maven consumer of io.schelm:$artifact:$engine_version"
    test -f "$repo/io/schelm/$artifact/$engine_version/$artifact-$engine_version.pom"
    test -f "$repo/io/schelm/$artifact/$engine_version/$artifact-$engine_version.jar"
    mvn -B -ntp -f "$probe/pom.xml" "-Dmaven.repo.local=$repo" \
        "-Dschelm.artifact=$artifact" "-Dschelm.version=$engine_version" \
        "-Dmdep.outputFile=$output/$artifact.classpath" \
        org.apache.maven.plugins:maven-dependency-plugin:3.9.0:build-classpath
    "${JAVA_HOME:?Select Java 21}/bin/java" --class-path "$(cat "$output/$artifact.classpath")" \
        "$probe/JacksonProvider.java" "$repo" "$jackson_version"
done
