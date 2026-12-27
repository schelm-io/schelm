# Render the Worker example from source

Build the ScHelm CLI and the two Packages for Worker, then render the same
deployment Model for test and production. The result is YAML you can inspect
locally. You need Git, a Java 21 JDK, a POSIX shell and access to the repositories
and Gradle dependencies. This walkthrough runs the build and Package assembly
tasks needed for Worker. It needs no Kubernetes cluster.

## Get the source

Select a Java 21 JDK for both Gradle and the `java` command, then confirm
`java -version` reports 21. The [local CLI build guide](build-cli.md) shows
how to set `JAVA_HOME` and select the same JDK for both.

Clone the two repositories side by side from a directory where neither
checkout already exists. Set `SCHELM_ENGINE_REVISION` and
`SCHELM_MANIFESTS_REVISION` to the exact source pair recorded by the
[qualification run](../agents/validation.md#one-complete-qualification-path)
for the Engine version you want to use.

```sh
git clone https://github.com/schelm-io/schelm.git
git clone https://github.com/schelm-io/schelm-manifests.git
git -C schelm checkout --detach "$SCHELM_ENGINE_REVISION"
git -C schelm-manifests checkout --detach "$SCHELM_MANIFESTS_REVISION"
cd schelm
```

## Build the CLI and Worker Packages

Run the remaining blocks from the Engine checkout in one shell. Use a fresh
Maven repository for this run so all producers see the same local build
artifacts. The commands below use `main` for both detached revisions. For a
different qualified branch, create the corresponding local tracking branch
and use the reference branch recorded for that repository in the receipt.

```sh
set -e
demo="$(mktemp -d "${TMPDIR:-/tmp}/schelm-first-render.XXXXXX")"
repo="-Dmaven.repo.local=$demo/maven"
manifests=../schelm-manifests

export ORG_GRADLE_PROJECT_schelmEngineVersion="$(./gradlew -q -PreferenceBranch=main :printVersion)"
export ORG_GRADLE_PROJECT_schelmManifestsVersion="$("$manifests/gradlew" -p "$manifests" -q -PreferenceBranch=main :printVersion)"
./gradlew "$repo" -PreferenceBranch=main publishToMavenLocal :schelm-cli:shadowJar
"$manifests/gradlew" -p "$manifests" "$repo" -PreferenceBranch=main \
  "-PschelmQualificationEngineVersion=$ORG_GRADLE_PROJECT_schelmEngineVersion" \
  publishToMavenLocal
./libraries/reference-supplier/gradlew -p libraries/reference-supplier "$repo" \
  publishToMavenLocal
./examples/reference-operator/gradlew -p examples/reference-operator "$repo" packageZip
./examples/worker/gradlew -p examples/worker "$repo" :worker-package:packageZip
```

The Engine supplies the CLI and build dependencies. Manifests supplies typed
Kubernetes and Strimzi resources. The Supplier build provides shared Kafka
schemas and rendering. The last two builds assemble the Operator and Worker ZIPs.

## Prepare and render the checkout

Copy the existing checkout descriptor, its Models and the ZIPs you just built.
`resolve` creates the content pins in `schelm.lock`. Keep that file for the
test and production renders.

```sh
checkout="$demo/worker"
cli=modules/cli/build/libs/schelm-cli.jar
mkdir -p "$checkout/models" "$checkout/packages"
cp modules/cli/fixtures/worker/schelm.yaml "$checkout/"
cp examples/gitops/environment-model/models/*.groovy \
  examples/gitops/worker-model/models/*.yaml "$checkout/models/"
cp examples/reference-operator/build/distributions/ops-package-0.1.0-SNAPSHOT.zip \
  examples/worker/worker-package/build/distributions/worker-package-0.1.0-SNAPSHOT.zip \
  "$checkout/packages/"

java -jar "$cli" resolve "$checkout"
java -jar "$cli" render "$checkout" --environment test > "$demo/test.yaml"
java -jar "$cli" render "$checkout" --environment prod > "$demo/prod.yaml"
printf 'Rendered YAML is in %s\n' "$demo"
```

Both outputs contain a ConfigMap, a KafkaTopic and a KafkaUser. Compare
`spring.kafka.bootstrap-servers` inside each ConfigMap's
`data['application.yaml']` document. It uses
`kafka-bootstrap.kafka-test.svc:9093` in test and
`kafka-bootstrap.kafka-prod.svc:9093` in production.

## Change a Model and render again

The [Worker application](../../examples/worker/README.md) consumes a jobs
topic that defaults to two partitions. Run this block once to add an override
to the copied Model and render test again.

```sh
cat >> "$checkout/models/application.acme-worker-application.yaml" <<'YAML'
services:
  messaging:
    jobs:
      partitions: 3
YAML
java -jar "$cli" render "$checkout" --environment test > "$demo/test-three-partitions.yaml"
```

The embedded `application.yaml` now has
`worker.messaging.jobs.partitions: 3`, and the KafkaTopic has `spec.partitions: 3`. The Package pins still apply because only the
checkout Model changed.

The same application-owned projection can write the document directly for
local Spring Boot tests; see [Worker's configuration-file example](../../examples/worker/README.md#runtime-configuration-as-a-file).

Continue with [Worker from Schema to deployment](worker-journey.md) to trace
this edit through editor schemas, a validation failure, application
configuration and the deployment handoff.

For your own integration, continue with [Package authoring](package-authoring.md).
If you rebuild a ZIP at the same path, begin with a new demo checkout or follow
the [CLI guide for deliberately selecting new Package bytes](build-cli.md#use-the-cli-with-finished-packages).
