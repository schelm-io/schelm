# Completed-Package CycloneDX SBOM

Every producer-built Application and Operations Package contains standard CycloneDX
JSON at `metadata/sbom.cdx.json`. This audit metadata describes the assembled
product. The trusted outer `package.yaml`, two GitOps whole-product pins and SBOM
have separate responsibilities. Consumption never resolves dependencies from the
BOM. The final outer archive hash is never embedded in its own BOM.

## Producer boundary

The producer-only [`package-sbom`](../../tooling/package-sbom) Java
library uses the actual trusted `ProductDescriptor` introduced by
the production runtime. It reads descriptor
bytes through that contract and uses its typed accessors; there is no independent
YAML/Properties parser, Package-class loading or Model execution in SBOM
construction. The library publishes as a normal Maven artifact and accepts
ordinary Java producer-evidence records, not Gradle API objects.

The current [Gradle adapter](../../tooling/gradle-plugin/src/main/java/io/schelm/gradle/GradlePackageGraph.java) collects
identity and relationships from real producer resolution and publication results.
The existing [assembly convention](../../tooling/gradle-plugin/README.md)
remains authoritative for selected membership, provided-version conflicts, role
owners and finished JARs. SBOM generation follows those exact selected bytes,
including JARs after executable-resource externalization. It does not export the
build tool's own classpath or the generator's dependencies.

`ProductSbom.Evidence` is an input to producer tooling only. Its records retain
selected file paths, known logical identities, POM paths, required external
providers, roots and component edges. `build/reports/package-sbom-evidence.json`
and the existing dependency report retain this evidence locally. These inputs
are not added as another consumer descriptor or as deployment data in the
Package. Maven can collect equivalent evidence using its own resolver and
publication metadata; no Gradle installation or Gradle DTO is part of the
consumer or Java library contract. A Maven adapter is outside this delivery.

CycloneDX **1.7** and `org.cyclonedx:cyclonedx-core-java:13.5.0` are pinned. The
standard Java model/generator/validator and its bundled JSON schemas own the
inventory format. CycloneDX, its Jackson dependencies and schema validator are
resolved on the producer tooling classpath. The explicit CLI
[promotion operation](package-promotion.md) now consumes this tooling; API, runtime
and renderer dependency pins remain unchanged. The CLI distribution consequently
contains the standard BOM validator and its selected Jackson closure. The old isolated experimental generator is removed.

Primary sources: [selected library source](https://github.com/CycloneDX/cyclonedx-core-java/tree/cyclonedx-core-java-13.5.0),
[standard JSON semantics](https://cyclonedx.org/docs/1.7/json/) and
[bundled schema](https://github.com/CycloneDX/cyclonedx-core-java/blob/cyclonedx-core-java-13.5.0/src/main/resources/bom-1.7.schema.json).

## Inventory semantics

| Input | Standard CycloneDX representation |
| --- | --- |
| Completed Package | `metadata.component`, type `application`, name/id and version from the typed descriptor, known Maven publication PURL with `type=zip`. No final outer archive hash. |
| Each selected JAR | `library`, exact SHA-256, one relative archive location in `evidence.occurrences`, and an artifact reference distinct from logical identity. Original JARs are not rewritten. |
| Known module/publication identity | Maven PURL, group/name/version and classifier/type qualifiers where applicable. Snapshot logical identity remains separate from exact bytes. |
| Own task-backed JAR | Known project identity; Maven PURL only when a matching thin-JAR publication is actually declared. |
| Unidentified file dependency | Actual filename/location/hash. No version, PURL or license is guessed from the filename or bytecode. |
| Executable Script/helper | One `file` component per typed descriptor selection under `render/`, with its exact unnormalized bytes, SHA-256 and relative location. No exhaustive resource inventory inside JARs. |
| Runtime/Operator Schema requirements | `isExternal: true` and `scope: required`, known resolver identities and provider descriptions. No bundled locations, deployed-byte hashes or claims of unreachability. |
| Logical Operator requirement | Separate external `application` component using descriptor id/version. No invented Maven coordinate or whole-product pin. |
| Dependencies | Standard `dependencies` entries derived from selected producer component edges, retaining references to external requirements. Known empty dependency lists remain empty; unknown Script/Operator/file closures are not asserted empty. |
| Available publication references | Direct POM project/VCS/license URLs and declared license names, using standard external-reference/license fields. No guessed SPDX mapping or source attestation. |

`isExternal` distinguishes required environment provision from membership in the
assembly. Neither `scope: excluded` (non-runtime use) nor `optional` correctly
means “provided”. Standard dependency `provides` concerns implementation of a
specification and is not used as a bundled/provided switch.

The adapter subtracts configured provided modules before generation. Its BOM
includes the selected bundled JARs, external Engine closure and exact shared
contract components. An external shared contract has the main-JAR identity and
the compile digest, with no occurrence in the Application ZIP. The Operator
reports the original offered artifact as a bundled member. Dependency edges
come from the selected producer component graph. The reviewed deployment lock
pins the two finished ZIP digests.

The current Gradle adapter deliberately supports **one selected variant and one
selected artifact per resolved component**, consistently across the bundled and
provided configurations. A unique classifier artifact is supported, including
its real PURL qualifier and dependency edges. Multiple artifacts/classifiers,
multiple selected variants or differing selected variants across configurations
are rejected before BOM emission. The adapter does not assign a component's
union of dependencies to each distinct artifact.

Artifactless metadata/platform subgraphs with no non-constraint path to a selected
artifact require no runtime-artifact edge. An artifactless intermediate that does
lead to a selected runtime artifact is explicitly unsupported and rejected: its
known path must not silently disappear or be invented as a direct artifact edge.
The focused controls exercise this resolvable producer shape, unique and multiple
classifiers, and distinct variant selections. These are adapter scope limits,
not claims of complete dependency evidence for unsupported shapes or limitations
of standard CycloneDX or the build-tool-neutral Java library.

Only directly available POM metadata is projected; inherited parent metadata is
not resolved by a second POM resolver. Missing metadata remains absent. The XML
reader rejects DTDs and external entities. Only HTTP(S) reference URLs without
userinfo, query credentials, fragments or unresolved placeholders are emitted;
repository locators/authentication and concrete deployment Models are not inputs.
No arbitrary POM properties are copied.

## Deterministic assembly and validation

`writePackageSbomEvidence` prepares shared producer evidence. `packageZip` requires
only its normal `writePackageSbom`; `repeatPackageZip` requires its independent
`repeatPackageSbom`, using a different timezone and Turkish locale. Neither BOM
generation task depends on the other. Each ZIP uses its respective real BOM.
`verifyPackageAssembly` and publication still require both archives and the
byte-for-byte comparison, covering BOM regeneration as well as packaging.

The library clears the metadata constructor's current timestamp, omits the
optional serial number, keeps BOM version 1, sorts components/edges/dependencies
and uses compact UTF-8 JSON without platform pretty-printer line endings. Gradle
preserves its existing stable ZIP ordering and disabled source timestamps. Fixed
inputs must yield byte-identical products on the qualified toolchain; this is
not a cross-JDK compression promise.

Every real `verifyPackageAssembly` still invokes the common production
`ProductArchive.validate(Path)` first. Original selected JAR/text comparisons,
provided exclusions and role checks remain. The same gate now validates the
embedded CycloneDX schema, compares locations and SHA-256 against actual archive
members, and regenerates the canonical BOM from original files and resolver
evidence to check identities and relationships too. No second consumer archive
policy is introduced.

The Java tooling tests retain reversed-evidence determinism, unknown identities,
external-required semantics, exact executable-text bytes, stale hashes, missing
and extra members, changed producer graph, malformed standard BOM and safe
metadata behavior. Real Gradle assembly fixtures independently assert ordinary
POM transitives, exact component hashes, provided edges and own task-backed
outputs, graph-scope rejection controls and independent normal/repeat task
dependencies. The full runner exercises the reference products and existing consumer
execution/publication boundaries.

## Reproduce and inspect

The [normal qualification instructions](../agents/validation.md) remain the
complete local/CI entry point. The build graph publishes runtime, then the
producer-only library, then dependent Package producers. For focused feedback from the engine root:

```sh
./gradlew :schelm-package-sbom:check
```

Inspect a validated product explicitly, without relying on archive-extension
recognition:

```sh
unzip -p /absolute/package.zip metadata/sbom.cdx.json > /absolute/sbom.cdx.json
```

The producer verifier demonstrates standard `JsonParser.validate` and parsing
followed by actual member/hash comparison. Ordinary JSON viewers can display the
result. A representative local inventory-only Trivy 0.76.2 control during the
approved preparation examined the extracted ordinary JAR/Script payload with
security scanners disabled. It identified zero components: those ordinary JARs
lack embedded Maven identity metadata even though the producer knows their real
POM graph and exact bytes. It did not reconstruct transitives, external contracts
or executable Groovy inputs. No additional scanner research was performed during
production integration.

This is an observed coverage limit, not a vulnerability/security qualification.
Do not assume arbitrary archive extensions are discovered or a third-party BOM's
standard metadata is fully consumed by every scanner. See Trivy's
[Java identification behavior](https://trivy.dev/docs/latest/coverage/language/java/),
[inventory generation](https://trivy.dev/docs/latest/supply-chain/sbom/) and
[third-party BOM consumption limits](https://trivy.dev/docs/latest/target/sbom/).
