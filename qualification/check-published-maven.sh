#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

if [[ $# -ne 3 ]]; then
    echo "Usage: $0 <isolated-maven-repository> <engine-version> <expected-jackson-version>" >&2
    exit 2
fi
repo="$(cd "$1" && pwd)"
engine_version="$2"
jackson_version="$3"
probe="$(cd "$(dirname "${BASH_SOURCE[0]}")/maven-consumer" && pwd)"
output="$(mktemp -d)"
trap 'rm -r "$output"' EXIT
for artifact in schelm-api schelm-runtime schelm-reference-platform-schema; do
    echo "Checking Maven consumer of io.schelm:$artifact:$engine_version"
    test -f "$repo/io/schelm/$artifact/$engine_version/$artifact-$engine_version.pom"
    test -f "$repo/io/schelm/$artifact/$engine_version/$artifact-$engine_version.jar"
    mvn -B -f "$probe/pom.xml" "-Dmaven.repo.local=$repo" \
        "-Dschelm.artifact=$artifact" "-Dschelm.version=$engine_version" \
        "-Dmdep.outputFile=$output/$artifact.classpath" \
        org.apache.maven.plugins:maven-dependency-plugin:3.9.0:build-classpath
    "${JAVA_HOME:?Select Java 21}/bin/java" --class-path "$(cat "$output/$artifact.classpath")" \
        "$probe/JacksonProvider.java" "$repo" "$jackson_version"
done
