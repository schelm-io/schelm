# ScHelm context

ScHelm renders deployment configuration from versioned Application and Operator
Packages and checkout-authored Models. The product owns the `schelm.io/` Kubernetes
annotation prefix and the `io.schelm` JVM and Maven namespace. See the [current
repository layout](README.md#repository-layout) and [CLI contract](modules/cli/README.md).

## Vocabulary and ownership

| Term | Meaning |
| --- | --- |
| Schema | KlumAST types that define the inputs, generated Builders, and JSON Schema for authoring. |
| Model | Concrete input authored as a Groovy or YAML file. Operations supplies deployment-specific Models. |
| Application Package | The application maintainer's versioned integration, including the concrete Schema and application-specific rendering. |
| Operator Package | The Operations-owned package providing its concrete Environment Schema and any original shared Fact contract JARs it offers. |
| Operations Project | Typed configuration for Operator profiles, stages and Environment file selection. Deployments can share it and keep independent selections, assignments and locks. |
| Supplier Recipe | A reusable Schema or Model library for Application Development. |
| Environment | The selected deployment context. It supplies Facts and Operations inputs to the application. |
| Fact | Typed information about the platform or a dependency, such as Kafka or PostgreSQL. |
| Domain | A semantic part of the Application contract, such as Kafka messaging or HTTP access. A Domain is a leaf of the Domain structure and may contain its own submodels. |
| DomainProvider | An Application or Supplier grouping that controls which Domains and child Providers it exposes. Provider and Domain are separate recommended roles. |
| Domain path | Provider-defined virtual path, relative to the queried Provider. It is distinct from KlumAST Model provenance, Fact binding and physical resource identity. |
| AppOp | A run-scoped joint view binding two independently completed Models and providing checked renderer inputs. |
| Renderer | The projection that turns a completed Application and its Environment into deployment output. |

## Binding vocabulary

| Term | Meaning | Example |
| --- | --- | --- |
| Inventory handle | Identifies one original Fact in the effective Operations inventory. Stage replacements and assignment targets use handles. | `pg-main` |
| Consumer contract | The exact advertised JVM `Class` the consumer requires. | `PostgresFacts` |
| Publication key | Logical name under which a value is advertised for a contract. | `orders.database` |
| Requirement role | Identifies one demand within an Application Package, qualified by its mount when present. | `records.audit` |
| Mount | Identifies one selected view occurrence. | `records` |
| Source member | Names the directly owned Application Model child selected for a view. An omitted member selects the root. | `primaryRecords` |

A binding address comprises its visibility scope, exact advertised `Class` and
publication key. An inventory handle and a publication key can share a spelling
by convention. One original can advertise several aliases. Checked AppOp
exports and successful Script publications enter the render catalog for one run
and follow its ordered visibility rules.

## Model, Package and rendering contracts

The [nested Domain Provider contract](modules/api/README.md#domain-discovery)
uses Provider-controlled typed queries over a virtual Domain namespace. The
default combines direct Domain and DomainProvider Clusters, prefixing
child query results with parent-assigned mount names. Original Model instances
and provenance are preserved; Domain paths do not implicitly determine physical
names.
Whole-Model traversal is an optional Provider implementation choice.
The [Kafka Topic contract](modules/api/README.md#kafka-topic-responsibility-and-access)
covers managed Topics, external references, literal and prefix selectors, and
read/write/read-write access. The reference renderers require one Kafka Domain.

The outer `package.yaml` descriptor declares the concrete Model roots,
Application preparation mode,
exact defining JARs and authoritative render text. Completed ZIP Packages retain
original component JARs under `lib/`; incidental thin-JAR descriptors do not
override the outer contract. Schelm owns YAML parsing, including duplicate-key rejection, and
uses KlumAST's generated `FromStruct` factories and Builder `applyStruct` for
construction and overlays. Schema JARs expose editor schemas under
`META-INF/schelm/json-schema/`. `@Struct.Required` controls field presence in
the editor schema. KlumAST and Bean Validation enforce completed-Model
constraints. See the [independent Operations delivery contract](docs/contracts/independent-operations.md)
for exact artifact admission, Fact assignments and the Operations workbench.
