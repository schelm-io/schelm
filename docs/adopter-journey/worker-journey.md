# Follow Worker from Schema to deployment

Start with [the first-render walkthrough](first-render.md) and complete its
three-partition edit. Keep the same Java 21 shell, Engine checkout and
`demo`, `repo`, `checkout` and `cli` variables. Here you will trace that
one edit through validation and application configuration to the resources
your deployment tooling can consume.

## Find the owners of the inputs

The application team defines the contract. In the
[Worker Schema](../../examples/worker/worker-schema/src/main/groovy/io/schelm/worker/WorkerApplication.groovy),
the Kafka Domain declares a managed jobs topic the Worker reads. This is the
declaration and its default.

```groovy
/** Jobs consumed and processed by this Worker. */
@KafkaTopicDefaults(partitions = 2)
ReadOnlyTopic jobs
```

`ReadOnlyTopic` declares required client access. The shared
[Kafka Schema](../../modules/api/src/main/groovy/io/schelm/api/Kafka.groovy)
defaults topic management to `MANAGED`, uses an integer for `partitions` and
validates the completed count against a positive minimum. This is why Operations can change
the managed topic's desired partition count while the Worker still only needs read rights.

The [Application Model](../../examples/gitops/worker-model/models/application.acme-worker-application.yaml)
sets the version and workload replica count. Your copy adds the
`services.messaging.jobs.partitions: 3` override from first render.
Operations supplies the Kafka endpoint, cluster and topic replication in the
[Test Environment](../../examples/gitops/environment-model/models/test.environment.groovy)
and [Prod Environment](../../examples/gitops/environment-model/models/prod.yaml).
The Prod Environment's `kafkaDeployments.order-worker` entry supplies the
production client identity and existing password Secret reference.
The [Worker Prod assignments](../../examples/gitops/worker-model/models/worker-prod-assignments.yaml)
bind `services.messaging` to the Environment's `messaging` Fact.
Select `test` or `prod` when rendering. The Worker preparer binds the Kafka
Domain to an original Fact in the selected Environment. Workload replicas and
Kafka partitions are separate inputs.

## Use the editor schema and check a rejected Model

The Application and Operations Package builds package their generated input schemas.
Export them from the resolved Packages, then point the copied Worker YAML
files at that export. The checkout descriptor already points to this
directory.

```sh
java -jar "$cli" schemas "$checkout" -s test
for model in "$checkout"/models/*.yaml; do
  sed 's|[.][.]/build/generated/schelm-json-schema/|../schemas/test/deployments/acme-worker/|' "$model" > "$demo/model-with-schema.yaml"
  mv "$demo/model-with-schema.yaml" "$model"
done
```

In a YAML editor that supports the modeline, inspect `services.messaging.jobs`
in the Application Model. The schema describes the declared inputs, including
Schema documentation where available. Model validation runs during rendering
even if you edit without schema support. See [editor schema export](build-cli.md#editor-schemas).

Try an invalid partition count in the demo copy. This block restores the
three-partition Model and prints the failure captured from stderr.

```sh
(
  model="$checkout/models/application.acme-worker-application.yaml"
  cp "$model" "$demo/worker-valid.yaml"
  trap 'cp "$demo/worker-valid.yaml" "$model"' 0
  sed 's/^      partitions: 3$/      partitions: -1/' "$demo/worker-valid.yaml" > "$model"
  if java -jar "$cli" render "$checkout" --stage test \
      > "$demo/invalid.yaml" 2> "$demo/invalid.log"; then
    echo 'Expected render to reject partitions: -1' >&2
    exit 1
  fi
  cat "$demo/invalid.log"
)
```

The failed render leaves the output file empty. The diagnostic identifies
`WorkerKafka#jobs` and `ReadOnlyTopic#partitions`. Look for this excerpt.

```text
ERROR: validation finding; declared rule: partitions must be positive
```

The [diagnostics reference](../../modules/cli/README.md#model-validation-diagnostics)
explains what the CLI can identify.

## Trace the application file and test its mapping

The [Worker preparer](../../examples/worker/worker-config-projection/src/main/groovy/io/schelm/worker/WorkerPreparer.groovy)
calls the [Supplier's preparation](../../libraries/reference-supplier/src/main/groovy/io/schelm/supplier/SupplierKafkaProjection.groovy)
with the completed Models and a scoped binding. The prepared view provides the
same original inputs and resolved names to configuration, KafkaTopic and KafkaUser
projections. The Application
retains ownership of Spring configuration. Its
[configuration projection](../../examples/worker/worker-config-projection/src/main/groovy/io/schelm/consumer/WorkerConfigEntriesProjection.groovy)
maps the Kafka endpoint to `spring.kafka.bootstrap-servers` and the jobs
name and count to `worker.messaging.jobs`.

The Worker [RenderScript](../../examples/worker/worker-package/src/main/render/10-worker.render.groovy)
takes the Supplier's resolved values and calls the application projection.
The application projection uses `ManifestYaml` to serialize the inner
document and chooses the `application.yaml` key. The
[Supplier's ConfigMap helper](../../libraries/reference-supplier/src/main/render/SupplierRender.groovy)
writes those entries as supplied. The outer manifest serializer encodes the
file contents as a string in the ConfigMap. The Package bundles the original
selected RenderScripts.

Run the Worker projection test using the Maven repository from first render.

```sh
./examples/worker/gradlew -p examples/worker "$repo" \
  :worker-config-projection:test --tests '*WorkerApplicationYamlSpec'
```

The [Worker projection test](../../examples/worker/worker-config-projection/src/test/groovy/io/schelm/consumer/WorkerApplicationYamlSpec.groovy)
constructs its own Models with three partitions and test endpoints. It
writes an `application.yaml` and checks that its UTF-8 bytes match the
ConfigMap value from the projection and that the partition count stays an
integer. The [file parity test](../../integration/reference-render/src/test/groovy/io/schelm/demo/ApplicationYamlRenderingSpec.groovy)
checks the same byte equality through the renderer using original scripts
from the finished ZIP. The CLI step below uses your edited checkout.
For your own application tests, pass the file from your local inputs to Spring Boot via
`spring.config.additional-location`. These checks exercise file content
and rendering. Application startup and cluster integration are separate
tests. See [author testing](author-testing.md) for running original scripts
against representative Models.

## Review the pinned render

Engine and Manifests are separate products. Each has one repository, one
release lifecycle and one product version. Modules, published JARs, Gradle
plugin markers and the CLI archive share the product version of the repository
that publishes them. An independently versioned product belongs in its own
repository.

The Worker Model's `version: '0.1.0'` identifies the application to deploy.
It is an application input. The Application and Operations Package coordinates
in the checkout identify the build artifacts used to render that input.

The [checkout descriptor](../../modules/cli/fixtures/worker/schelm.yaml)
selects the Worker Application and Operations ZIPs, both Environment Models, the Worker
Application Model and Prod Fact assignments. Review the Prod pins at
`locks/prod/operations/default.lock` and
`locks/prod/deployments/acme-worker.lock` with the descriptor and Model changes.
The CLI renders from the verified ZIPs. Changing the partition count changes a
Model. Selecting a newer Package for Prod calls for
[reviewing the role's new pin](build-cli.md#use-the-cli-with-finished-packages).

```sh
java -jar "$cli" render "$checkout" --stage test --output "$demo/worker-rendered"
```

The output directory is generated and replaced on each successful render.
The outer `worker-rendered/application.yaml` is a bundle of Kubernetes
resources. The inner ConfigMap key also named `application.yaml` is the
Worker's runtime file. In test, its jobs section contains these values.

```yaml
worker:
  messaging:
    jobs:
      name: "order-worker-jobs"
      partitions: 3
```

The rendered KafkaTopic uses the same physical topic name and partition
count. This excerpt omits metadata and the replica count.

```yaml
kind: "KafkaTopic"
spec:
  partitions: 3
  topicName: "order-worker-jobs"
```

Render `prod` into a separate
directory to review its endpoint and credential reference before handing the
bundle off. Package digests pin ZIP content, rather than a Pod's
configuration. If the workload uses a config hash to trigger a rollout,
the workload author owns that policy and decides which application content
to hash. The Worker bundle does not supply a workload or rollout policy.

## Hand off to your deployment tooling

The bundle contains a ConfigMap with the application file, a Strimzi
KafkaTopic for the managed topic and a KafkaUser with the client's
permissions. The target cluster needs the Strimzi resource definitions
and a controller that reconciles them. Review the target namespace, the
Kafka cluster placement and the production Secret reference in your own
deployment context.

The production KafkaUser references a Secret for Strimzi's user
authentication. The workload author supplies Kafka client authentication
and credentials separately, following the selected Environment's credential
policy. The KafkaUser Secret reference does not configure Spring Boot.
Keep credential values out of the generated `application.yaml`.

Your workload definition needs a volume sourced from the rendered
ConfigMap in the same namespace. Select its `application.yaml` key, mount it read-only at a path
such as `/etc/app/application.yaml`, and point Spring Boot at that file
with `spring.config.additional-location=file:/etc/app/application.yaml`.
The [Order workload fixture](../../modules/cli/src/test/groovy/io/schelm/cli/ExecutableJarSpec.groovy)
asserts the file mapping in the rendered Deployment. Worker leaves the
workload definition to the application or deployment team. For the test
ConfigMap above, this is the relevant part of a workload's Pod template.

```yaml
spec:
  volumes:
    - name: config
      configMap:
        name: order-worker-runtime
        items:
          - key: application.yaml
            path: application.yaml
  containers:
    - name: worker
      volumeMounts:
        - name: config
          mountPath: /etc/app
          readOnly: true
```

Give the reviewed stage's bundle and your workload definition to your
deployment tool, such as the GitOps controller that owns the application's
target environment. ScHelm's role ends with the generated files. For deeper
producer setup, see [Package authoring](package-authoring.md). For typed
target coverage, see the [Manifests library](https://github.com/schelm-io/schelm-manifests).
