# Built-in Script Package renderer

An Application chooses either `renderer: {type: fully.qualified.Class, jar:
lib/exact.jar}` or `renderer: {script: {}}`. The two forms are mutually exclusive.
The Script form is a fixed host implementation in `kubernetes-renderer`; runtime
loads that one platform class through its own loader. There is no Package-selected
implementation class, fictitious renderer JAR, scanning, service registry or third
runtime Package role. Class rendering remains useful for native integrations such
as Keycloak.

The Script form requires nonempty `targets` and `scripts.entries`. Each target
group declares its original Package JAR and the fully qualified names it owns.
Each selected target declares its required `TargetResource.scope` (`NAMESPACED`
or `CLUSTER`). Targets retain one explicit original defining JAR. Registration
verifies the selected loader, defining artifact, concrete Klum Schema,
directly declared `@TargetResource` and exact public unkeyed `Create` factory.
The root annotation supplies the output `apiVersion` and `kind`. Registration
rejects payload fields mapped to either key, including inherited aliases, and
requires matching GVK, scope and original-file digest across annotated
ancestors. Factory construction runs the ordinary Klum lifecycle. Keyed root
inference is excluded.

## Scope authority

Scope belongs to the target library alongside GVK and original-schema provenance.
The Application selects exact types; it does not repeat or override their scope.
`TargetResource.scope` is mandatory and has no default. Supplier CRD libraries
own the declaration just as the maintained Kubernetes target library does.

The maintained library's ordinary build qualifies compiled annotations against
hash-pinned originals. CRDs supply `spec.scope`, bound to the selected group,
kind, version and exact schema pointer. Kubernetes Swagger supplies an explicitly
selected `scopePath` create operation: its GVK, body/response schema references,
API route and required path parameters establish scope. This original endpoint
selection is build-time provenance, not Application configuration. The optional
bootstrap uses the same qualification and emits the annotation; normal builds
still compile maintained sources directly.

GVK/source digest alone does **not** establish scope. No cluster lookup,
class-name heuristic, rendered namespace inspection or unknown-kind default is
used. Different target versions of one Group/Kind must agree on scope. Exact
class/defining-JAR checks precede use of the annotation. The final Kubernetes
check still reports VIOLATION versus UNCHECKABLE, including missing identity,
namespace or unknown scope introduced by postprocessing. Operations supplies
`defaultNamespace` explicitly.

## Resources written as trees

A Script may render a resource that has no target class by stating its scope at
the call: `render(Scope.NAMESPACED) { put 'apiVersion', 'external-secrets.io/v1'; ... }`,
with `Scope` from `io.schelm.targets.TargetResource`. The body is a `TreeBuilder`
(`target-support`): `put`/`nest` take literal keys, `putPath`/`nestPath` expand
dotted paths, `putNull`/`putNullPath` write a deliberate null, and a null value
is omitted. Repeated `nest` blocks may add distinct children to one branch; a
Map passed to `put` is a complete value. Supplied values are validated and
copied before anything is created; GStrings become Strings, and a Map with a String
and a GString key of the same text is rejected with the path.

The tree uses the same YAML emitter, ledger, ownership postprocessing, bundle and
duplicate check as typed targets. The declared scope is never inferred from a
missing namespace. It joins the target-owned scopes for this invocation; the
same Group/Kind with a different scope, from a target or from another call,
fails. `apiVersion`, `kind` and `metadata.name` remain the identity the final
check reads, validated by `TreeBuilder.kindOf` for Script runs and test support
alike. The tree gives no schema checking of the output. A Package still declares
its targets; a Package whose selected Scripts only write trees renders as usual.

## Joint Preparation and provisions

Every Application Package declares its preparation mode. Use
`preparation: {mode: trivial}` when the selected renderer needs only the two
independently completed Models. For a joint Package declare its
`preparation: {mode: joint, type: example.DeploymentPreparer, jar: lib/example.jar}`.
The Gradle producer supplies the JAR through `preparationOwner`, selected from
the bundled dependencies. The host checks the original defining JAR and
calls the public `JointPreparer` once before invoking the renderer.

The preparer validates its joint requirements and returns a typed Prepared View
owned by the Application. The host builds a `PreparationResult` with that exact
view in `view()` and its checked initial Shared Values in `values()`.
The Prepared View can expose consumer contracts through public instance
`@Provides` methods with no arguments, including methods marked on an implemented
interface. Annotated methods run once.
A bare `@Provides` uses the return type's existing default key. Use
`@Provides('example/archive')` to name one of multiple views of a contract.
Methods can also declare a different assignable contract with `type`.
The original references become initial Shared Values before selected-entry
preflight. Renderer Scripts read them through matching typed `@Requires`
local declarations. A JVM renderer uses `context.requirePreparedView(Contract.class)`
for its typed view, or `context.preparationResult()` for the host’s view and
checked values together. The result is absent in trivial mode.
A joint Package prepares even when its view supplies zero values.

The [JointPreparationSpec](../../modules/runtime/src/test/groovy/io/schelm/runtime/JointPreparationSpec.groovy)
scenario “the render context exposes the prepared view and its checked values”
checks that these two accessors preserve the original view and provision
references, and that requiring a view in trivial mode fails.

### Provide values explicitly

A Prepared View can implement `PreparedValueProvider` to enumerate its
provisions with `providedValues()`. Use this method for all of that view's
provisions when you implement the interface.

```groovy
record ExplicitProvisions(DatabaseDetails details) implements PreparedValueProvider {
    @Override List<PreparedValues.Value> providedValues() {
        [new PreparedValues.Value(new RunKey<DatabaseDetails>('records/primary', DatabaseDetails), details, 'primary')]
    }
}
```

With an endpoint of `pg.dev`, a Script's
`@Requires('records/primary') DatabaseDetails database` receives the original
object with that endpoint. The exact contract class and the key both identify the
Shared Value. The [JointPreparationSpec](../../modules/runtime/src/test/groovy/io/schelm/runtime/JointPreparationSpec.groovy)
scenario “an explicit provision carries the original Fact under its exact contract
and key” checks the host's result, key, class and object identity.

The [Worker Package](../../examples/worker/worker-package/build.gradle) selects
the Supplier's `KafkaService` view over its `services` child. A deployment can
assign a different Kafka Fact through the assignment role `services.messaging`.
The [stage-specific Order example](../../examples/order/FACT-ASSIGNMENT.md) pairs
one completed Application with two Environments.

### Selected preparation views

List always-required plain and Canvas views under `preparation.views`. The
finished descriptor records each view's defining JAR and optional mount. A
`sourceMember` selects one directly owned Schema child of the Application. Omit
it to select the original Application root. Keep Java constructor parameter
names with `-parameters` or use `groovyOptions.parameters = true` for Groovy.
Use the compiled input names as roles and prefix Supplier roles with their mount.

For example, an Orders Model owns two instances of the Supplier's settings.
Operations publishes the `main` and `audit` endpoints as `PostgresFacts`.

```groovy
@DSL class PreparationOrders extends Application {
    RecordsSettings records
    RecordsSettings archive
}
@DSL class RecordsSettings { String label; String databaseKey }
@DSL class PreparationOperations extends Environment { PostgresFacts main; PostgresFacts audit }

final class PlainOrders {
    final PreparationOrders model
    final PostgresFacts database

    PlainOrders(@FromModel PreparationOrders model, @Requires('main') PostgresFacts database) {
        this.model = model
        this.database = database
    }
}

@Canvas final class RecordsView {
    @Donor @FromModel RecordsSettings settings
    @Donor @Requires(from = 'databaseKey') PostgresFacts database
}
```

```yaml
# Application Model
version: '1'
records: {label: records, databaseKey: main}
archive: {label: archive, databaseKey: audit}
```

```yaml
# Operations Environment body for the selected stage
main: {host: primary.internal}
audit: {host: archive.internal}
```

```yaml
# Finished package.yaml fragment
preparation:
  mode: joint
  type: example.RecordsPreparer
  jar: lib/orders.jar
  views:
    - {type: example.PlainOrders, jar: lib/orders.jar}
    - {type: example.RecordsView, jar: lib/records.jar, mount: records, sourceMember: records}
    - {type: example.RecordsView, jar: lib/records.jar, mount: archive, sourceMember: archive}
```

The host resolves every input before constructing any selected views. Each
occurrence is constructed once, in descriptor order. `@FromModel` receives the
original completed Model. `@Requires` takes an exact advertised Fact contract.
A `from` selector reads one String key from the declared source type. An
assignment overrides the key for its specific role, such as `archive.database`.
A view that receives a Model argument still needs that Model when its Fact
roles are assigned.

The joint preparer receives the same typed instance on repeated lookups. It still
runs if the renderer reads no exports. Use ordinary typed constructors and the
same `FactBindings` for conditional requirements and for final composition.

```groovy
final class RecordsPreparer implements JointPreparer<PreparationOrders, PreparationOperations> {
    CheckedRecords prepare(PackageMetadata metadata, PreparationOrders orders,
                           PreparationOperations operations, FactBindings bindings) {
        def plain = bindings.view(PlainOrders)
        def archive = bindings.view(RecordsView, 'archive')
        if (plain.database.is(archive.database))
            throw new IllegalArgumentException('Archive and orders need distinct Facts')
        new CheckedRecords(plain.database, archive.database)
    }
}

final class CheckedRecords {
    private final PostgresFacts database
    private final PostgresFacts audit

    CheckedRecords(PostgresFacts database, PostgresFacts audit) {
        this.database = database
        this.audit = audit
    }

    @Provides('example/database') PostgresFacts getDatabase() { database }
    @Provides('example/audit') PostgresFacts getAudit() { audit }
}
```

The Script receives the checked provision values. For `main` at
`primary.internal` and `audit` at `archive.internal`, the data map for a
renderer contribution is `[databaseHost: 'primary.internal', auditHost: 'archive.internal']`.

```groovy
@Requires('example/database') PostgresFacts database
@Requires('example/audit') PostgresFacts audit
def data = [databaseHost: database.host, auditHost: audit.host]
```

The [SelectedPreparationSpec](../../modules/runtime/src/test/groovy/io/schelm/runtime/SelectedPreparationSpec.groovy)
scenario “a plain view and two Supplier Canvas mounts receive the original Models
and Facts before checked rendering” captures that map from the Script and checks
reference identity and construction counts.

### Provides on an interface

Mark the getter on the provider contract so each implementation can share it
without repeating the annotation.

```java
public interface DatabaseProvider {
    @Provides DatabaseDetails getDatabaseDetails();
}
```

When a Prepared View implements `DatabaseProvider`, the host calls the
implementation once and publishes the original reference under the default
`DatabaseDetails` key. A covariant implementation keeps the key declared on
the annotated interface. An ordinary RenderScript can select a Canvas that
implements the same interface with `@Project DatabaseCanvas database`.
The getter is then a provision of that entry. It runs once after the Script
and its `finally` blocks complete successfully and is available to later
entries. Both paths use the existing typed `@Requires` declaration.

Declare a provision once for a getter and its overrides. Provision addresses
are checked by exact contract and key. Distinct advertised contracts may share
a key.

“A DatabaseProvider getter publishes under the declared interface return type”
in [JointPreparationSpec](../../modules/runtime/src/test/groovy/io/schelm/runtime/JointPreparationSpec.groovy)
checks the default key, original reference and one getter call. “A selected
projection publishes its interface getter after successful completion” in
[ProvidesSpec](../../modules/runtime/src/test/groovy/io/schelm/renderscript/ProvidesSpec.groovy)
checks publication after the Script succeeds.

## Output and execution

The first contract forms one YAML bundle from **all** ledger contributions in
execution order. The default is `application.yaml`; `renderer.script.bundle`
may select a safe relative `.yaml`/`.yml` path, including named subdirectories.
Empty complete output fails. Multi-file assignment is deferred; there is no new
driver language. The existing finalizer, postprocessing, ArtifactChecks and
Directory Publisher own their existing boundaries. Any later failure prevents
publication of a partial result. Bundle formation preserves values and origin
ranges; duplicate destinations and unassigned contributions remain errors.

The existing authoritative Script inputs and local-directory replacement rules
remain in force. Each entry receives only its own `metadata`, `environment`,
`model` bindings and captured helper compilation inputs. The runtime validates
product/root/target ownership before evaluating Models, restores TCCL and closes
the selected product loader on both success and failure. Deployment input never
selects JVM class names. Typed Environment roots
provide the same independently completed Environment to both renderer forms.

## Supplier recipe and qualified examples

`libraries/reference-supplier` is an independently published Schema,
projection and text library. Its SupplierKafkaProjection resolves shared names
against Facts, constructs Topic views for admitted rows, and prepares KafkaUser
before resource emission. The Topic RenderScript claims the exact
`standard-supplier/kafka-topics` key of contract type `KafkaTopics` and invokes the maintained target Builder.
Applications select the original Supplier provider or a local implementation of
that interface.

Order and Worker each own their configuration-entry mapping and select the
Supplier Kafka resource entries and ordinary derived providers. Producers copy explicitly
selected text from the finished Supplier JAR into the authoritative outer
render plan, preserving the original Supplier JAR. The two neutral Application products `sync-service` and
`api-service` select the same Supplier entry/helper/optional-output Scripts. They
do not enumerate low-level resource renderers. Both declare the Supplier-owned
complete Environment definition and use different `deadLetter` names solely from
Environment data. api-service also exercises `manifests/resources.yml`.

Disabled optional output contributes nothing. Enabled optional output without its
required value fails in the later Supplier Script after earlier contributions,
without replacing the previously published result. Enabled Kafka requirements
must resolve normally. Failed Facts, naming and projections remain errors. The initial Order test/prod golden files capture the complete
pre-Built-in CLI output, including ownership formatting. The current executable
must reproduce their exact bytes, in addition to schema/value qualification.
