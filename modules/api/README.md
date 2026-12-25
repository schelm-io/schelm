# ScHelm API

## Provided by

The ScHelm Product Development team provides this small, reusable Schema
foundation. Application Development and Operations build their more specific
Packages on these contracts.

It currently provides:

- the base `Application`, `DomainProvider`, `Domain`, `Environment`, and `Fact` types;
- `EnvironmentProvider` as the construction root for named Environments;
- common Kafka, PostgreSQL, HTTP, workload, and resource-policy vocabulary;
- typed Kafka topic naming strategies: `TemplateNamingStrategy` and
  `ExplicitNamingStrategy`, sharing the abstract `NamingStrategy` contract;
- Fact binding contracts and their lifecycle handler;
- logical Package metadata, including an explicit JAR/directory descriptor reader;
- `ApplicationPackageRenderer` and `PackageRenderContext` for Package rendering;
- JDK-only artifacts, contributions and source-identity value contracts;
- file loading through concrete Schema factories with optional construction context; and
- portable GDSL metadata for wrapper-free `*.acme-platform-environments.groovy` Models.

The API is deliberately small. It does not define concrete Operations
Environments, an application such as Order, a deployment Model, Kubernetes
objects, renderer discovery, or CLI orchestration.

## Position in the flow

```text
ScHelm API
   ├── used by Operations Packages
   └── used by Application Packages
```

Both sides share the structural vocabulary without introducing a dependency
from one concrete Package to another.

## Domain discovery

`Application` extends the abstract Groovy `DomainProvider` Schema base. A grouping
extends `DomainProvider`; a semantic leaf extends `Domain`. Both remain ordinary
KlumAST Models with their original ownership and companion metadata.

```groovy
@DSL
class Integrations extends DomainProvider {
    MyKafka messaging
}
@DSL
class MyApplication extends Application {
    Integrations services
}

Map<String, Kafka> domains = application.getAllDomains(Kafka)
// services/messaging -> the original application.services.messaging
```

The two direct `@Cluster(includeNulls = false)` views are `domains` and
`domainProviders`. They expose direct fields, including inherited fields, rather
than scanning helper subtrees. `getAllDomains(type)` filters direct leaves by
assignability and calls each child's **overridable typed query**, prefixing its
returned paths with the child's local mount name. The default returns an
immutable insertion-ordered Map: direct names sorted lexically, then sorted
child mounts with each child's relative result sorted lexically. No identity
deduplication occurs, so aliases remain separate entries.

A Provider can override the query to hide placeholders or expose selected
contained or linked Domains. Return paths relative to that Provider and only
values matching the requested type, for example:

```groovy
@Override
<T extends Domain> Map<String, T> getAllDomains(Class<T> type) {
    [messaging: internal.selected, alias: linked]
        .findAll { path, domain -> type.isInstance(domain) } as Map<String, T>
}
```

The parent validates every delegated path and value before mounting it. Paths
must have nonblank slash-separated segments; empty segments, `.`/`..`, leading
or trailing slashes and backslashes fail. Mounts are single local names.
There is one namespace across all Domain types: a path cannot name different
Domains depending on the requested type. For a valid Provider, a narrow query is
exactly the assignability filter of `getAllDomains(Domain)`, preserving both keys
and original instance identities. Custom Providers own this consistency contract
as well as their visibility choices; a type query must not reveal another namespace.
Aliases remain distinct paths to one instance.

Duplicate detection occurs at each insertion into the **current query's** composed
result, after direct type filtering and child typed delegation. It rejects repeated
paths even for identical instances. A broad `Domain` query therefore detects
mixed-type collisions; a narrower query can miss an invalid collision with a
filtered-out type. The default does not perform an extra broad query to validate
every narrow query. Custom Providers must reject collisions within their own
exposure before a Map could silently overwrite them, and maintain consistent
results across types. Consumers needing a complete namespace check can explicitly
query `Domain`.

The default detects
active delegation cycles using identity only for cycle detection; mounting the
same Provider twice is allowed. Overrides must return a finite Map and are
responsible for their own custom recursion and root result contract.

Virtual paths select and describe Domains. They do not select Environment Facts,
rename physical resources or replace KlumAST Model/construction paths. Binding
remains explicit Schema policy: the [Worker](../../examples/worker/README.md)
uses an OWNER-phase root-Environment conversion before the existing FactBinding
handler. Multi-Domain discovery supports multiple Kafka Domains with distinct
Fact mappings, while the current Order and Worker renderers explicitly require
one Kafka Domain. Multi-Kafka Operations input scope and client aggregation are
separate decisions; `Environment.kafkaDeployments` remains Package-ID keyed.

## Kafka topic naming

`KafkaFacts.topicNaming` supplies the Environment default. The Kafka Domain's
`topicNaming` relationship is an `OPTIONAL_LINK` with an explicit `@LinkTo`
fallback to its bound Facts. A Domain can compose its own strategy or link an
existing completed instance; either takes precedence over the Fact default.

`NamingStrategy.nameFor(...)` receives the selected Environment, bound
KafkaFacts, concrete topic, Application Package ID, and logical topic key.
`TemplateNamingStrategy.template` supports `{application}`, `{environment}`,
`{topic}`, `{cluster}`, and `{partitions}`. `ExplicitNamingStrategy.names` maps
logical topic keys to exact physical names. `applications` entries override shared
names by exact Application Package ID; `KafkaFacts.applicationTopicNaming` supplies
the ordinary authoring helper. Strategy types are chosen explicitly. Naming
validates blank/missing names, while the resolved Topic contract owns physical
identity compatibility; the strategy imposes no unconditional uniqueness rule.

`Kafka.resolveTopicNames(...)` produces an immutable map before consumer
projection. Application configuration, Strimzi topics, and user ACLs consume
the same result. Missing mappings, unknown placeholders, blank names, and
competing managed identities report actionable errors. Compatible external
references may share a physical exact Topic with each other and one managed
declaration. Prefix and literal selectors with the same text remain distinct.

## Kafka Topic responsibility and access

Each `KafkaTopic` declares independent semantic fields:

| Field | Default / permitted values | Meaning |
| --- | --- | --- |
| `management` | `MANAGED` (default), `EXTERNAL` | This deployment manages desired state, or only references Topics. No Kafka/Kubernetes lookup occurs. |
| `pattern` | `LITERAL` (default), `PREFIX` | Exact physical Topic name or a physical name prefix for access/configuration. Names contain no invented wildcard suffix. |
| `access` | Optional `READ`, `WRITE`, `READ_WRITE` | Required client rights, independent of responsibility and Schema origin. |
| `partitions` | No base default; positive when supplied | Required for managed Topics, optional exact-reference requirement for external Topics, forbidden for prefixes. |

`ReadOnlyTopic`, `WriteOnlyTopic` and `ReadWriteTopic` fix their effective access
including in Supplier subtypes. They allow an explicit matching `access` value;
a contradictory value fails completed-Model validation. `GenericTopic` and custom
base subtypes require explicit `access` for the standard user projection; absent
access grants no rights and fails usefully. `getEffectiveAccess()` exposes the
resolved direction without storing or inferring policy from Provider position.
A GenericTopic without access may still serve a Topic-only projection.

Managed Topics must be `LITERAL`. An external literal or prefix needs no
creation-only partitions or replication factor. An external literal may state
partitions as a requirement; equal resolved exact Topic identities must have
compatible supplied requirements. Prefixes cannot carry a partition requirement.
The standard Strimzi Topic projection requires positive `KafkaFacts.topicReplicas`
only when creating managed resources. External references remain in the resolved
name map for application configuration and ACLs; resource-name overrides for them
have no effect because they emit no resource.

Supplier/Application Schemas own their Topic contract and which authoring fields
they expose. These base defaults and ordinary Builder/Struct overlays permit
`management`/`pattern` changes; there is no universal immutable Supplier policy or
Operations authority inferred from containment. Schema-specific constraints may
restrict those overrides. Existing Order/Worker Topics retain managed/literal
behavior and their field-specific partition defaults.

Within one Kafka Domain (one bound service), repeated compatible external exact
references and one managed declaration may share a physical name. Distinct
managed declarations conflict even with equal partitions; their configurations
are never merged. Linked aliases of the same managed declaration and the same
physical name emit one resource; all alias resource-name overrides must agree
and are validated. Distinct literal and prefix selectors are not
competing desired-state owners. Domain virtual paths, original Model provenance,
service binding and resolved physical Topic/client names remain separate.
Cross-Domain conflict detection, resolved-client aggregation and multi-client
Operations scope are **not** implemented; Order/Worker still require exactly one
Kafka Domain. The current Package-ID-scoped client naming/credential contract is
unchanged.

YAML/`FromStruct` use the exact enum tokens in the table. Generated JSON Schemas
expose those enums and the positive partition bound, without unconditionally
requiring partitions. Management/pattern/partition relationships and fixed subtype
access checks are runtime completed-Model rules, not projected JSON Schema
conditionals. The [neutral Supplier fixture](../../integration/fixtures/kafka-access/README.md)
qualifies these contracts across separate JARs and complete Package/CLI inputs.

## Rough Helm counterpart

There is no one-to-one chart counterpart. The closest analogy is the common
Helm type and execution vocabulary shared by all charts, combined with the
base contracts normally repeated in organization-specific library charts.
ScHelm makes that foundation an explicit, typed API.

## Published boundary

The [development baseline](../../README.md) specifies the framework pin.
`ModelFileLoader` owns YAML
parsing and passes the resulting Map to the public `Create.FromStruct` factory.
Its Java YAML reader consumes Jackson tokens directly with strict duplicate-key
detection. Root, owned-child and data-Map duplicates reject with the source path
before construction or authored operations execute. Input is UTF-8. No JSON text
intermediate or String-to-number guessing is involved.

The Model codec accepts finite integers and decimals with at most **1,000
characters in the numeric scalar text** (including sign, radix prefix,
underscores, decimal point and exponent; excluding YAML quotes/tags). Integers
are exact, using Integer/Long where they fit and BigInteger otherwise. Decimals
are exact BigDecimal values with scale **−1,000 through +1,000**, inclusive.
There is no rounding; even values beyond signed 64-bit remain exact. This fixed
codec budget reuses Jackson's existing 1,000-character number ceiling; the same
scale budget prevents short exponents from causing unbounded later expansion.
Non-finite, malformed or oversized numeric values reject with source, escaped
JSON Pointer and line/column, without echoing their value or parser snippets.
Quoted numeric text stays String. The existing Jackson YAML scalar resolution
remains in use. Models require one mapping document and String keys. Quote keys
that YAML resolves as numbers, booleans, null or timestamps (or use `!!str`).
Anchors/aliases and merge keys reject rather than becoming anchor-name Strings
or ineffective merge-looking data. Quoted `'<<'` and `!!str <<` remain literal
String keys. Unknown/custom tags, sets and mismatched explicit tags reject;
the supported explicit tags are `!!str`, `!!int`, `!!float`, `!!bool`, `!!null`,
`!!binary`, `!!map`, `!!seq` and `!!timestamp`, with matching node shapes.
Explicit null must carry a null spelling recognized by the existing resolver.
Timestamp-looking values (including `!!timestamp`) remain lexical Strings,
without date construction, normalization or timestamp validation. Binary scalars
remain canonical Base64 Strings. Complex keys and multiple documents reject.
This intentionally narrows previously silently tolerated constructs; it adds no
reference expansion, merge processing, YAML dialect or roundtrip capability.
The bounded differential record
compares the former loader and this policy.

Codec acceptance precedes and does not widen the Schema-selected KlumAST Struct admission.
The Schema still selects target-type conversions (including legitimate floating
point conversion), target ranges and completed-Model constraints. In particular,
heterogeneous `Map<String,Object>` payloads require native `@Struct.RawData`
on that exact declaration in public KlumAST 4.3.0-m.5. See the
nested configuration contract.
The ordinary closure overlay supplies completed context LINKs and caller
overrides after input and before one root PostApply/lifecycle tail. A failed
input retains earlier effects and does not execute the overlay. The fixed
Operations path instead copies the selected base into an active typed child,
then uses `Builder.applyStruct`; it does not define arbitrary file layering.
Groovy files use their ordinary Factory/Template authoring path.

The exported `klum-ast-bean-validation` module enforces Jakarta constraints at
completion. JVM percentages use inclusive `@Min(0)`/`@Max(100)`, Kafka partitions
use `@Min(1)`, and optional Kafka names use a nullable `@Pattern` preserving Java
`String.isBlank()` semantics. Numeric bounds are hard JSON Schema constraints;
the Java-specific whitespace regex is retained as description text, since its
syntax has no portable JSON Schema projection. Runtime null acceptance does
not admit explicit YAML null. Object/graph checks retain their existing rules.

Schema producers publish self-contained input artifacts and additional public
`*.builder-body.schema.json` artifacts for filename-keyed `KafkaDeploymentInput`
and `OpsEnvironment` roots. Body schemas omit the caller-supplied root key;
ordinary properties such as `SecretReference.key` remain writable. Raw-input
schema-only `@Struct.Required` marks Application.version (inherited across the
published API boundary) and OrderApplication.config. These members must be
present for external JSON Schema validation. `FromStruct`, ordinary DSL and
active Builder `applyStruct` do not enforce this presence policy; an overlay
can supply omitted members before completed-model validation. Environment and
Fact LINKs remain outside the raw input language. Runtime `@Required` is separate.

`ApplicationPackageRenderer` is published in this API artifact. Packages implement
`render(PackageMetadata, Environment, Application, PackageRenderContext)`, returning
`RenderOutput` (contributions plus deferred formation/check policy). The runtime applies
[postprocessing](../runtime/POSTPROCESSING.md), finalizes and checks before returning
`ArtifactSnapshot`. The runtime supplies completed Models and its selected loader;
context carries selected renderer/optional target artifact, optional local input
directory and explicit check namespace. Each Package validates the inputs it needs.
There is no compatibility dispatch or alternate String renderer contract.

Artifacts, destination/finalization/check contracts and their contribution/source
value types live in Java/JDK-only API packages. The API has no runtime implementation
dependency. Runtime supplies planning/execution; target backends supply wire/YAML
adapters. A standalone [Java consumer](../../integration/java-consumers/api/build.gradle)
compiles and invokes the renderer contract using only the published API. Current
independent Package and executable checks are in the [full qualification](../../docs/agents/validation.md).

The build publishes `io.schelm:schelm-api` at the Engine version, including
binary, sources, Javadocs, Gradle module metadata, and the portable GDSL
variant. Consumers use the generated KlumAST builders from the binary artifact;
generated DSL source mirrors are local IDE materialization products and are not
part of the sources JAR.

From this project directory:

```sh
./gradlew :schelm-api:check :schelm-api:publishToMavenLocal
```

This directory can be imported directly as an independent Gradle project. See
`BOUNDARY-QUALIFICATION.md` for the verified
publication and IDE workflow.
