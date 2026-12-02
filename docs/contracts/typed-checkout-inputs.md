# Declared typed checkout data inputs

## Contract

Declare a small `inputs` map in the **Application Package's authoritative outer
package.yaml**. Each name fixes one concrete unkeyed Klum Schema root, its exact
defining JAR, packaged editor schemas and a required/optional flag. The name also
identifies a direct, same-named, exactly typed **LINK** member on the Application.
There is no arbitrary attachment path, class selector or adapter registry.
Only the Application Package declares inputs in this first slice; the Operator
still owns the selected Environment. Types/adapters may come from ordinary
Supplier libraries in the existing trusted Package graph.

Operations selects one local file for each declared input under `models.inputs`.
The extension fixes YAML (`.yaml`/`.yml`) or JSON (`.json`) decoding. Both produce
the same admitted structured mapping, then invoke the fixed Schema's ordinary
`Create.FromStruct(mapping, source)` factory. Root lists use a typed wrapper
containing a List; the example uses one Map of reusable TopicDeclaration entries.
File selection never names a JVM type or executable adapter.

Completed inputs are available before the authored Application runs. **Binding
and consumption are separate**: ScHelm explicitly declares/selects/constructs/binds
inputs; the Application Schema chooses how to consume them. An explicit
`@Builder.Method` suits optional, configurable or order-dependent adaptation.
An existing `@AutoCreate` method suits invariant adaptation and is recommended
for this catalog. Both construct fresh semantic children in the same normal
Application lifecycle. Core has no adapter metadata/dispatch and adds no phase.
Importing is not a generic overlay and does not feed render targets. A later
generator format can use a Package-owned DTO and change Application-owned
adaptation while retaining the semantic Domain contract. Initial decoding covers YAML and JSON
only; other formats need a later bounded decision, not a plugin system.
Input roots are standalone data contracts; Environment-dependent policy runs in
the Application, with no implicit input-to-input loading dependencies.

The necessary alternatives are a single bundle root (adds an intermediate Schema
and file-to-member assembly contract) or automatic post-load merging (hides
policy and is too late for completion). Prefer named direct LINKs with
Schema-owned consumption. Neither general ordered composition nor a new
dependency is needed.

## Producer and Operations journey

The following descriptor excerpts omit unchanged Package graph/render and
deployment Package-selection fields; they are not complete standalone descriptors.

```yaml
# Producer: outer Application Package package.yaml
roots:
  application:
    type: neutral.CatalogApplication
    jar: lib/catalog-schema.jar
inputs:
  topicCatalog:
    type: neutral.TopicCatalog
    jar: lib/catalog-schema.jar
    schemas: [neutral.TopicCatalog.schema.json]
    required: true
```

`required` is mandatory and Boolean, with no implicit truthiness/default. Input
names must be direct member identifiers, distinct from reserved `environment`.
Reject duplicate/unknown metadata, nonconcrete/non-DSL or keyed input roots,
missing/wrong defining JARs and missing/mismatched LINK members before loading
checkout data. Reuse Package graph admission, exact class source checks and
packaged-schema validation; a same-named class elsewhere is not interchangeable.
No new Package role or additional archive is introduced.

```yaml
# Operations: deployments/north/schelm.yaml (excerpt)
deploymentId: neutral-north
models:
  application: application.yaml
  environments: ../../shared/environments.yaml
  inputs:
    topicCatalog: generated/topics.yaml
```

```yaml
# generated/topics.yaml — only data; maintained by an external generator
entries:
  events: {partitions: 3, enabled: true}
  deferred: {partitions: 2, enabled: false}
```

Equivalent JSON selects `generated/topics.json` instead:

```json
{"entries":{"events":{"partitions":3,"enabled":true},"deferred":{"partitions":2,"enabled":false}}}
```

The trusted Schema uses ordinary public KlumAST constructs. This compact example
shows the semantic mapping; file selection and binding belong to the runtime,
while this Schema owns consumption. Imports are from `com.blackbuild.klum.ast.*`,
`io.schelm.api.*`, `com.blackbuild.klum.ast.layer3.AutoCreate` and
`jakarta.validation.constraints.Min`.

```groovy
@DSL class TopicDeclaration {
    @Key String name
    @Required @Struct.Required @Min(1L) Integer partitions
    Boolean enabled = true
}
@DSL class TopicCatalog {
    @Struct.Required Map<String, TopicDeclaration> entries
    @Validate void entryContract() {
        assert entries != null : 'entries must be a mapping'
        entries.each { name, item ->
            assert name != null && !name.isBlank() : 'blank logical key'
            assert item != null && item.enabled != null : 'null entry or enabled'
        }
    }
}
@DSL class CatalogTopic extends KafkaTopic { @Key String name }
@DSL class CatalogKafka extends Kafka {
    @Field(members = 'entry') Map<String, CatalogTopic> entries
    // Cluster selects fields, so expose this collection explicitly.
    @Override Map<String, KafkaTopic> getTopics() {
        Collections.unmodifiableMap(new LinkedHashMap<String, KafkaTopic>(entries))
    }
}
@DSL class CatalogApplication extends Application {
    @Required @Field(FieldType.LINK) NeutralEnvironment environment
    @Required @Field(FieldType.LINK) TopicCatalog topicCatalog
    @Required @Field(FieldType.PROTECTED) CatalogKafka messaging

    @AutoCreate void importTopics() {
        assert messaging == null : 'messaging already supplied'
        def catalog = topicCatalog
        def selectedFacts = environment.messaging
        messaging {
            facts selectedFacts          // exact Environment-owned LINK
            catalog.entries.each { name, item ->
                if (item.enabled == true) {
                    entry(name, partitions: item.partitions,
                          management: KafkaTopicManagement.MANAGED,
                          pattern: KafkaTopicPattern.LITERAL,
                          access: KafkaTopicAccess.READ)
                }
            }
        }
    }
}
```

`NeutralEnvironment` is an ordinary concrete Environment Schema with
`KafkaFacts messaging` and the Supplier's naming strategy. Platform/shared
prefixes belong there or in the corresponding Facts, not in another Application.
The Package supplies this type and its existing Environment declaration normally.
Names, management, access and positive partitions remain semantic responsibilities:
this example deliberately chooses managed literal read access. It is not a
universal mapping of arbitrary generator fields to Kafka resources. A Supplier
helper can encapsulate the loop, but shortening a render Script does not remove
this mapping work.

Operations authors only the handwritten Application configuration; catalog
consumption is this Schema's invariant:

```yaml
# application.yaml
version: '1'
```

Equivalent Groovy is `version '1'`. `@AutoCreate` constructs messaging once,
after authored input and root PostApply, before ownership/link/default phases,
materialization and validation. Its conflict check fails if another trusted
path already supplied messaging; it never overwrites that member. The required
flag requires a source selection, independently of this consumption policy.

For an Application that instead needs explicit activation, put the same mapping
body in `@Builder.Method void importTopics()` and omit the automatic hook.
Public KlumAST 4.2.1 accepts the parameterless command in structured input:

```yaml
# Alternative explicit-consumption Schema only
version: '1'
importTopics: {}
```

Groovy uses `importTopics()`. There is no redundant declaration-name argument.
`null` or `true` is not the parameterless operation's grammar. A Boolean helper
is also supported when both true and false have meaningful Schema-owned policy;
it is unnecessary for this example. Core dispatches neither pattern. An optional
input has its own typed LINK and explicit absence policy.

Ordinary workload/configuration fields remain handwritten. The completed
Application exposes `messaging` through normal Provider queries; the normal Kafka
projection consumes `getTopics()`, naming, management and access. No Script reads
the raw file. The current reference projections require one Kafka Domain; this
example stays within that boundary and makes no cross-Domain aggregation claim.

## Loading and ownership lifecycle

1. Verify both finished Packages and existing `schelm.lock` pins as today. Admit
   declarations against the trusted Application class and exact JAR sources.
2. Validate all checkout selections before Application construction. Enumerate
   explicit dependency identities: declaration name, Package identity/archive
   pin, concrete type/defining archive member, selected format and normalized
   resolved local source (or explicit absent optional input). Make this record
   available for later processing.
3. Read/decode selected files once per invocation; retain source identity with
   those bytes/decoded inputs rather than rereading them in helpers. Construct and
   complete each typed input with ordinary KlumAST and Bean Validation. Input
   validation failure stops before rendering/publication.
4. Load/compose/select the Environment through the existing path. Preserve the
   exact selected completed instance. Begin one fresh Application construction;
   bind Environment and present completed inputs to their fixed LINK members
   **before** applying authored YAML or executing authored Groovy operations.
5. Let ordinary authored helpers or existing Schema lifecycle hooks consume the
   input; ScHelm does not invoke an adapter. Input objects
   retain their own ownership; LINKs do not copy/reparent them. Build new semantic
   children owned by the Application, assigning admitted values deliberately.
6. Complete and validate the Application normally, verify context identities
   **and null for each absent optional selection**,
   then use the existing rendering, target validation and publication boundaries.

The loader supplies completed LINK context through a **context-only value
Template** before either frontend authors the Application. This replaces the
previous YAML post-authored LINK overlay and retains ordinary scalar-context
overlay behavior. Public 4.2.1 rejects ambiguous null named LINK arguments, so
absent optional slots are reserved and checked but omitted from Template seed
arguments. For YAML, the sequence is:

```groovy
def supplied = context.findAll { name, value -> value != null }
def seed = schema.Create.Template.With(supplied) // completed context LINKs only
schema.Template.With(seed) {
    schema.Create.FromStruct(parsedApplication, sourceName)
}
```

This invokes root PostCreate, authored input, root PostApply and the ordinary
phase tail once each, matching the qualified Groovy context-seed path. Template
creation adds no lifecycle callbacks. `With(context) { applyStruct(...) }` is
**not equivalent**: applyStruct contributes another PostApply, yielding two root
PostApply callbacks despite matching final values. Do not use that combination for this
loader seam. Both one-PostApply paths allow the AutoCreate method's newly created
children to receive Owner, defaults, PostTree and normal validation. See the
exact lifecycle evidence.
The context Template preserves the completed LINK targets; it copies no authored
Application, completed Application graph or Environment graph. Never mutate a
completed Application to attach data.

The runtime owns reserved context members. YAML attempts to supply them fail;
Groovy construction must retain exact Environment/input identities, checked
before render. Trusted Package/Model code remains executable and unsandboxed;
this is an ordinary construction contract, not a security isolation mechanism.

The example hook owns the complete protected `messaging` member. Direct
authored messaging input is rejected by the Schema's protected Builder boundary;
the explicit-helper alternative rejects repeated import. No order grants overwrite
rights. More flexible Schemas must expose explicitly disjoint authored/generated
members or a helper with a declared collision rule; duplicate logical keys and
competing managed Topic ownership fail rather than merge. Keep existing resolved
physical-name compatibility checks. There is no generic deep merge, implicit
last-write-wins, or automatic ownership inferred from data origin.

## Admission and failure semantics

Package source-selection requiredness and Schema LINK validation are independent:

| Declaration | LINK `@Required` | Admission |
| --- | --- | --- |
| Required | Yes | Valid; require source selection and ordinary LINK validation. |
| Required | No | Valid; Package requires the source even though Schema validation does not. |
| Optional | No | Valid; omitted selection must remain null. |
| Optional | Yes | Inconsistent; reject trusted declaration before loading data. |

Inspect the actual declared LINK field, including inherited declarations, for
the public `@Required` marker; `@Struct.Required` describes structured authoring
presence, not this binding rule. Do not require equality between the two forms
of requiredness or build a second general constraint validator.

Declared input LINKs must not infer defaults or another source. Reject known
field-level `@Default`, `@LinkTo` and `@AutoCreate` fillers during trusted
declaration admission. Schema hooks, type-level automatic policies, initializers
and ambient Templates must also respect reserved context members. Ordinary
validation and the final identity/null postcondition catch substitution outside
the small recognized annotation check and fail before render; there is no claim
of static analysis of arbitrary trusted Schema code. The probe demonstrates
Default, LinkTo and a PostCreate hook filling an absent LINK, which would fail
that postcondition. Plain optional LINKs stay null. No KlumAST #1115 dependency
or parallel Schema validator is introduced.

| Input condition | Behavior |
| --- | --- |
| Unknown checkout declaration | Reject, identifying the selection and allowed names. |
| Required selection absent | Reject before Application construction. |
| Optional selection absent | Leave the non-required LINK null; retain an explicit absent dependency record. Schema consumption must handle absence deliberately; any substituted object fails before render. |
| Present selection blank, null or non-String | Reject; never reinterpret as absent or cwd. |
| Selected file missing/unreadable, including optional | Reject; optional permits omission, not a broken selection. |
| Source location | Nonblank relative local path resolved from the containing `schelm.yaml` directory, normalized independently of cwd. `..` permits explicitly shared checkout data; absolute paths, URLs, globs, discovery and network retrieval are excluded in the first slice. |
| Unsupported extension | Reject; do not sniff, execute Groovy data, or fall back to another format. |
| Malformed root, duplicate key, unknown member or wrong type | Fail parsing/admission/construction with available source/member context; never partially publish. |
| Changed/added/removed entries | Reconstruct a fresh input and Application each invocation. No previous-result merge; removed entries disappear from the complete new output. |

The initial structured subset uses UTF-8, one mapping/object root, String map
keys, ordered maps/lists, strings, booleans, exact bounded integers/decimals and
null. Reuse the existing guarded YAML decoding and Jackson dependencies for a
strict JSON counterpart. Reject duplicate keys, trailing/multiple documents,
nonfinite numbers, YAML anchors/aliases/merge keys and arbitrary JVM/custom tags.
Preserve original numeric accuracy and current numeric budgets; no intermediate
double conversion. Declared data uses `ModelFileLoader.readData`/`loadData` for YAML and JSON.
Application/Environment Model `load` remains Groovy/YAML; JSON is not executable
Model input.

Decoder admission does not imply a Schema accepts every value:

| Value | Meaning at the typed/adapter boundary |
| --- | --- |
| Absent member | Use ordinary Schema default/required validation. No truthiness substitution. |
| `enabled: false` | Explicit false; example suppresses that entry's semantic Topic. |
| Zero | Preserve numeric zero. A field allowing zero accepts it; Topic partitions reject it by positive constraint. |
| Empty String/List/Map | Preserve empty values; field constraints decide validity. An explicit empty catalog means zero generated Topics, not reuse old ones. |
| Explicit null | Preserve at decoding; the trusted Schema/public constructor decides acceptance. This catalog rejects null entries/collection/`enabled`; public 4.2.1 FromStruct also rejected the probe's optional String null while omission remained null. These are concrete type-admission findings, not a permanent global ScHelm null restriction. Do not strip null or reinterpret it as omission/deletion. |

Do not infer nullable-container or presence semantics from unpublished upstream
APIs. A format DTO with different absence/null semantics must validate and adapt
those explicitly, without altering canonical Domain policy.

## Authoring, diagnostics and reproducibility

Generate the TopicCatalog authoring JSON Schema with the current public KlumAST
Gradle schema task, package it in the declared defining JAR under
`META-INF/schelm/json-schema/`, and expose it through the existing `schemas`
extraction route. The new input metadata must be included in that route's
validation/extraction. Associate the extracted schema with either YAML or JSON
in the editor externally; do not inject `$schema` into semantic data. Arbitrary
topic keys share one TopicDeclaration schema. Required fields use
`@Struct.Required`. The automatic example's Application schema exposes `version`,
with no import operation. The explicit alternative's parameterless helper is
described as an empty object. LINKs and protected messaging are excluded, with
honest `x-klum-unsupported` relationship annotations. Cross-field/physical-name
constraints, LINK identity, adapter policy and completion validation remain
runtime responsibilities.

Use existing diagnostic ownership and validation projections. A parser can report
its actual file/pointer/line/column. KlumAST construction receives the source name
and can supply its real member/construction paths. An adapter can identify
`topicCatalog`, the file and `entries/events` because it knows that key; it must
not invent an exact source line, retain raw input dumps, or claim that newly
constructed semantic children automatically inherit original YAML locations.
Failure after semantic validation should retain available semantic paths and
adapter input context honestly. No RawData, YAML-specific KlumAST API or universal
source-map service is assumed on public 4.2.1.

`schelm.lock` continues to pin **only finished Application/Operator archives**.
Models/generated files are reviewed Git content; the external generator and its
upstream materialization remain surrounding-workflow inputs. This design records
declared dependency identity before Application construction; it implements no
data locks, cache, digest/fingerprint algorithm or network fetch. Trusted arbitrary
file reads do not become declared dependencies automatically.

One Package can serve `deployments/north`, `south`, `east` and `west`, each with its
own descriptor/Application/generated file, unique stable `deploymentId` and
separate complete output directory/product. They can select the same shared
Environment file and Environment name. Each independent invocation selects its
own completed Environment instance; sharing source does not create a shared JVM
Application graph. This is not a multi-instance runtime manager or permission to
read peer Applications. Shared naming policy stays in Environment/Facts, while
deployment/output identities remain distinct from Package ID and Domain paths.
