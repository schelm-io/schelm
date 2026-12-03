# Build and validation

Use Java 21 and the Gradle Wrapper for the affected build. The current build
pins Groovy 5.1.3, KlumAST 4.3.0-m.1 and Spock 2.4-groovy-5.0.
See the [dependency policy and lock update procedure](dependencies.md).

## One complete qualification path

Check out exact engine and manifests revisions. The published Java consumer
check uses its [checksum-pinned Maven Wrapper](../../qualification/maven-consumer/.mvn/wrapper/maven-wrapper.properties).
Install checksum-verified kubeconform v0.7.0 on PATH. Create a Python
environment and install
[yaml-validation-requirements.txt](../../qualification/yaml-validation-requirements.txt)
and set `SCHELM_TARGETS_PYTHON` to its Python executable. Fetch and verify the
[pinned Keycloak contracts](../../examples/keycloak/README.md#reproduce-the-artifact-checks).

From the engine root:

```sh
bash qualification/qualify.sh /absolute/new-results /absolute/keycloak-upstream /absolute/schelm-manifests
```

The output directory must be new. The runner publishes the engine and all three
Gradle plugin markers into an isolated Maven repository. It compiles, checks and
publishes manifests against that repository, then builds the reference Supplier
and fixtures and the independent Packages. The final stage exercises the real
CLI and published consumers with those finished artifacts. The runner records
source revisions, local artifact hashes, phase logs and JUnit results.

Use `--fresh-cache` only for an explicit public dependency resolution check. It
also records source/dependency hashes and uses a new Gradle home. Standard checks
reuse the ordinary Gradle dependency cache. A new local baseline is distinct
from hosted qualification, which runs through the same engine entry point.

The engine CI workflow takes an exact manifests Git revision from
`SCHELM_MANIFESTS_REVISION`. The manifests workflow takes an exact engine Git
revision from `SCHELM_ENGINE_REVISION`.

## Focused checks

- Engine only: `./gradlew build` assembles and checks the engine modules and
  tooling. The renderer checks require checksum-verified kubeconform v0.7.0 on
  PATH. The API probe covers generated nested-configuration schemas. The runtime
  Java publisher probe compiles against the finished API and runtime JARs.
- Manifests: publish engine prerequisites into an isolated repository, then use
  the [manifests build](https://github.com/schelm-io/schelm-manifests), including
  its Java consumer and original-schema checks.
- Authoring: publish the engine, markers and manifests, then run the
  [reference Supplier](../../libraries/reference-supplier/README.md) or a
  specific [external producer](../../integration/external-producers/README.md).
  Use the same `-Dmaven.repo.local=/absolute/repository` for every build.
- CLI: `./gradlew :schelm-cli:shadowJar` builds the executable.
  `./gradlew :schelm-cli:checkPublishedPackages` runs the CLI Package journeys and
  original-schema validators. Point `-Dmaven.repo.local` at the isolated
  repository containing the reference ZIPs. Select the pinned manifests checkout
  with `SCHELM_MANIFESTS_DIR` or `-PschelmManifestsDir=/absolute/checkout` and use
  the Python environment described above.
- CLI distribution: `./gradlew :schelm-cli:shadowDistTar` builds the versioned
  archive. The complete qualification path exercises its extracted launcher
  against the independently built Order and Operator Packages. The check uses
  OpenSSL and the build JDK's `keytool` to prepare a synthetic loopback HTTPS
  peer. The log records the host, Java build, archive and contained JAR digests.

Use the complete path for changes to published contracts, Package verification,
runtime assembly or a new engine/manifests pairing. It exercises original Script
execution and sharing, classloader identity, independent producer metadata and
repeat assembly, real output preservation and pinned offline rendering.

## Source license headers

The root `./gradlew spotlessCheck` checks the Apache-2.0 SPDX header on
maintained Java, Groovy and Gradle sources, including standalone builds and
RenderScripts. Use `./gradlew spotlessApply` to add it. Spotless applies only
the header step. Build outputs, the Gradle Wrapper, pinned upstream material,
data and documentation are outside this check. The root LICENSE covers the
repository's first-party material.

Published JARs carry the ScHelm license in `META-INF/LICENSE`. Structured GDSL
classifiers use the owning Maven publication's license metadata and companion
main or sources JAR. Their entries follow the KlumAST classifier format.
