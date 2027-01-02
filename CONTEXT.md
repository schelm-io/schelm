# ScHelm context

ScHelm renders deployment configuration from versioned Application and Operations
Packages and checkout-authored Models. The product owns the `schelm.io/` Kubernetes
annotation prefix and the `io.schelm` JVM and Maven namespace. See the [current
repository layout](README.md#repository-layout) and [CLI contract](modules/cli/README.md).

## Vocabulary and ownership

| Term | Meaning |
| --- | --- |
| Schema | KlumAST types that define the inputs, generated Builders, and JSON Schema for authoring. |
| Model | Concrete input authored as a Groovy or YAML file. Operations supplies deployment-specific Models. |
| Application Package | The maintainer's versioned ScHelm integration for a service, Kubernetes operator installation, a set of resources or a similar deployment. It includes the concrete Schema and rendering. |
| Operations Package | The Operations-owned package providing its concrete Environment Schema and any original shared Fact contract JARs it offers. The archive descriptor uses `kind: operations`. |
| Operations Project | Typed configuration for Operations Profiles and stage-specific Environment and Fact sources. Deployments can share it and keep independent selections, assignments and locks. |
| Operations Profile | A named Operations Package selection in an Operations Project. The project descriptor registers these under `profiles`. |
| Supplier Library | An ordinary dependency JAR containing reusable Schemas, helpers or render sources for Application Developers. |
| Stage | A repository-declared selection such as `dev` or `prod` that selects Operations inputs and lock policy for the target. |
| Environment Model | The typed Operations Model completed from the selected inputs. It supplies Facts and Operations values to the Application. |
| Defaults Scope | A registered hierarchy of shared Application defaults used to construct a deployment's Application Model. |
| Release Group | An exact declaration of deployment keys with a shared versioned selection. A local release group admits the exact eligible subset for one checkout Stage. |
| Fact | Typed information about the platform or a dependency, such as Kafka or PostgreSQL. |
| Domain | A semantic part of the Application contract, such as Kafka messaging or HTTP access. A Domain is a leaf of the Domain structure and may contain its own submodels. |
| DomainProvider | An Application or Supplier grouping that controls which Domains and child Providers it exposes. Provider and Domain are separate recommended roles. |
| Domain path | Provider-defined virtual path, relative to the queried Provider. It is distinct from KlumAST Model provenance, Fact binding and physical resource identity. |
| Joint Preparation | Package-owned binding and validation of the completed Application and Environment Models. The preparer returns a typed Prepared View. The host pairs it with checked Shared Values in a `PreparationResult`. |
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
by convention. One original can advertise several aliases. Checked values from Joint Preparation
seed the render catalog for one invocation. A Script publishes to
later entries after it succeeds.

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
