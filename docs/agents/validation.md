# Build and validation

Use Java 21 and the Gradle Wrapper for the affected build. The current build
pins Groovy 5.1.3, KlumAST 4.3.0-rc.2 and Spock 2.4-groovy-5.0.
See the [dependency policy and lock update procedure](dependencies.md).

## Product versions and IDE preparation

The root builds use the independent Takt 0.2.2 plugins from the Gradle Plugin Portal.
Paired CI explicitly selects Takt's Git-only mode after admitting both exact
Git contexts. The job's GitHub event belongs to only one repository; it must
not be applied to the companion or the later Sonar source checkout. Existing
event/SHA checks and the tested synthetic PR-merge checkout remain authoritative.
Run `./gradlew -q :printVersion` in each repository to read the version for
its own Git context. Engine modules, plugin markers and the CLI distribution
share the Engine value. The three Manifests libraries share their own value.

Use full Git history, tags and named branch refs. Clean development builds
include the commit, and dirty development versions contain `.uncommitted`.
For a detached checkout, pass `-PreferenceBranch=<local-branch>` when the
commit is on that branch's first-parent history. Takt can also identify an
admitted tag directly. `./gradlew -q :canRelease -Pversion.stage=final`
checks release prerequisites and reports a proposed version.

`:prepareIde` uses the native KlumAST source mirror and configured JSON Schema tasks.
Modules without explicit JSON roots do not schedule an empty projection.
The separate Manifests root runs the compiler tasks that produce its typed
models and Builders. Standalone [RenderScript producers](../../tooling/gradle-plugin/README.md#local-renderscript-editor-metadata)
can opt in to the lifecycle and keep their direct commands.

## One complete qualification path

Check out exact engine and manifests revisions. The published Java consumer
check uses its [checksum-pinned Maven Wrapper](../../qualification/maven-consumer/.mvn/wrapper/maven-wrapper.properties).
Install checksum-verified kubeconform v0.7.0 and make `openssl` available
on PATH. Use a Java 21 JDK with `keytool` to build the artifacts and
prepare the archive check's synthetic HTTPS fixture. Create a Python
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
and fixtures and the independent Packages. The remaining checks exercise the real CLI and
published consumers with those finished artifacts, including the
[Supplier/Application binding check](../../integration/projection/README.md#finished-supplier-and-application-binding-check).
The runner records source revisions, local artifact hashes, phase logs and JUnit results.

After the CLI distribution check, the Independent Operations archive gate
overlaps the external producer, author testing, declared inputs, promotion,
Keycloak and Kafka checks. Each lane uses at most two Gradle workers. The
archive gate has its own Maven staging copy, Gradle home and generated
projects. Both lanes must pass before coverage reporting. The runner retains
the phase logs and writes exit statuses and durations to
`qualification-tails.json` in the output directory.

Use `--fresh-cache` only for an explicit public dependency resolution check. It
also records source/dependency hashes and uses a new Gradle home. Standard checks
reuse the ordinary Gradle dependency cache. A new local baseline is distinct
from hosted qualification, which runs through the same engine entry point.

The engine CI workflow takes an exact manifests Git revision from
`SCHELM_MANIFESTS_REVISION`. The manifests workflow takes an exact engine Git
revision from `SCHELM_ENGINE_REVISION`. Both check out full Git history.
For a companion revision outside the first-parent history of `main`, CI takes
the corresponding full branch ref from `SCHELM_MANIFESTS_QUALIFICATION_REF`
or `SCHELM_ENGINE_QUALIFICATION_REF`. The current PR uses its actual
synthetic merge commit and ref. The local paired runner accepts
`SCHELM_ENGINE_REFERENCE_BRANCH` and `SCHELM_MANIFESTS_REFERENCE_BRANCH`
for admitted detached checkouts.

The runner passes the staged Engine version to Manifests as
`schelmQualificationEngineVersion`. The paired Supplier, Application and
other downstream builds still take the Takt versions as `schelmEngineVersion`
and `schelmManifestsVersion`. The Manifests POM and Gradle module metadata
record the support library used to compile the artifacts. Keep the source,
version and artifact receipts together. Use a separate stage for each paired
run. Ordinary Manifests publication uses its committed Engine pin.

See [engine coverage and SonarQube Cloud](coverage.md) for the optional
analysis and the coverage boundary in hosted CI.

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
- KlumCLI: `./gradlew :klum-cli:test` runs the owning tests. The
  [finished-library replay](../../modules/klum-cli/README.md#verify-the-staged-library)
  checks the callable and standalone logging paths against a fresh stage.
- CLI: `./gradlew :schelm-cli:shadowJar` builds the executable.
  `./gradlew :schelm-cli:checkPublishedPackages` runs the CLI Package journeys and
  original-schema validators. Point `-Dmaven.repo.local` at the isolated
  repository containing the reference ZIPs. Select the pinned manifests checkout
  with `SCHELM_MANIFESTS_DIR` or `-PschelmManifestsDir=/absolute/checkout` and use
  the Python environment described above.
- CLI distribution: `./gradlew :schelm-cli:shadowDistTar` builds the versioned
  archive. The complete qualification path exercises its extracted launcher
  against the independently built Order, Records API, Records Store and
  Operations Packages.
  The log records the host, Java build, archive and contained JAR digests.
  It validates the exported release selection, grouped and independent
  descriptors and Application authoring views with a Draft 2020-12 validator.
  The [Records journey](../adopter-journey/gitops-repositories.md#admit-and-promote-a-local-release)
  checks the complete Test and Prod output, target identities, original
  component JARs and schema resource bytes, stage-specific admission proofs,
  and preservation after a failed render or admission. The complete runner
  also compares the thin installed reader with the direct shaded JAR and
  extracted launcher.

Use the complete path for changes to published contracts, Package verification,
runtime assembly or a new engine/manifests pairing. It exercises original Script
execution and sharing, classloader identity, independent producer metadata and
repeat assembly, real output preservation and pinned offline rendering.

## Replay the archive with a Java 21 JRE

Build the archive and publish the finished Package inputs with a Java 21 JDK.
Run the following from the engine root with the pinned manifests checkout and
a new absolute Maven repository path. The macOS AArch64 verification used
Zulu 21.0.2+13-LTS for these Wrapper builds.

```bash
export JAVA_HOME=/absolute/path/to/jdk-21/Contents/Home
manifests=/absolute/path/to/schelm-manifests
repository=/absolute/path/to/new-maven-repository

export ORG_GRADLE_PROJECT_schelmEngineVersion="$(./gradlew -q :printVersion)"
export ORG_GRADLE_PROJECT_schelmManifestsVersion="$("$manifests/gradlew" -p "$manifests" -q :printVersion)"
./gradlew "-Dmaven.repo.local=$repository" :schelm-cli:shadowDistTar :schelm-cli:installDist publishToMavenLocal
"$manifests/gradlew" -p "$manifests" "-Dmaven.repo.local=$repository" \
  "-PschelmQualificationEngineVersion=$ORG_GRADLE_PROJECT_schelmEngineVersion" \
    publishToMavenLocal
for producer in libraries/reference-supplier examples/reference-operator examples/order examples/standard-applications; do
    "$producer/gradlew" -p "$producer" "-Dmaven.repo.local=$repository" publishToMavenLocal
done
```

The archive probe makes cold copies of the Order and Records checkouts from
their descriptors and Models and takes the finished ZIPs from the same
repository. `prepareGitOpsFixtures` resolves Order up front and exports its
schemas through the direct JAR. Using its prepared Order state would skip the
archive's cold resolve. The JVM test suite's HTTPS fixture runs a
JSSE peer backed by PKCS12. The focused archive probe runs a Python peer that
loads a PEM certificate and private key, generated together by OpenSSL.
`keytool` imports the certificate into the probe client's truststore.
One macOS AArch64 run took 19.90 seconds wall time for the extracted-archive
probe with finished artifacts. In a separate warm Wrapper profile,
generating the scripts and compressing the tar took 0.66 seconds of task time
with the shaded JAR up to date.

Run just the archive probe with the JRE selected in `JAVA_HOME` and the Python
environment from the complete qualification prerequisites. The macOS AArch64
verification used the Temurin 21.0.13.1+2 JRE, which includes `keytool` and has
no `javac`. The probe uses `keytool` only for TLS fixture preparation.
Installed ScHelm uses the JRE's `java`.

```bash
jre=/absolute/path/to/jdk-21.0.13.1+2-jre/Contents/Home
"$jre/bin/java" -version
test ! -e "$jre/bin/javac"

JAVA_HOME="$jre" "$SCHELM_TARGETS_PYTHON" qualification/qualify-cli-distribution.py \
    "modules/cli/build/distributions/schelm-$ORG_GRADLE_PROJECT_schelmEngineVersion.tar.gz" \
    modules/cli/build/libs/schelm-cli.jar "$repository" /absolute/path/to/new-archive-results \
    --thin-launcher modules/cli/build/install/schelm/bin/schelm
```

The typed Invocation generates CLI help and supplies the callable entry points.
Check it through the typed Invocation and the packaged CLI. Published JSON Schema
checks cover checkout descriptors and role schemas, including `OperationsProject`
and the outer `package.yaml` contract.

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
