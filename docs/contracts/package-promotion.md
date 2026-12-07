# Local Package promotion

`schelm promote` is an explicit producer/release operation on a finished local
compiled Package. It does not compile, resolve dependencies or evaluate Package,
Model or renderer code.

```sh
java -jar schelm-cli.jar promote candidate.zip \
  --to-version 1.2.0 --output release.zip
```

The initial supported transition is exactly `X.Y.Z-rc.N` to the same `X.Y.Z`:
nonnegative decimal major/minor/patch with no leading zeroes and positive decimal
RC number with no leading zeroes. Case, separators and suffixes are significant.
SNAPSHOT, arbitrary prereleases, version increments and repeated promotion of a
Final are rejected. This is a release convention of this command, not a universal
Package version policy. `--version`/`-V` reports the ScHelm executable version;
`--to-version` selects the new intrinsic Package version. Existing help, logging,
quiet, verbose and stacktrace rules apply.

Inputs are format `1`, representation `compiled`, runtime contract `1` ZIPs
accepted by `ProductArchive.validate`, with the current producers' standard
CycloneDX 1.7 BOM envelope. Promotion requires that BOM even though ordinary
runtime consumption can accept a product without it. The BOM's stable
`schelm-package` subject reference is retained; its name, kind and source version
must agree with the descriptor. A subject PURL, when present, must be a current
Maven ZIP PURL with the same version. Promotion changes that PURL's version and
the subject version. Nested components, `provides` graph edges and additional subject metadata/envelopes
are outside this initial producer envelope and are rejected rather than
silently left stale. Numeric component evidence retains exact decimal precision, including values
that would underflow a binary floating-point representation. Component records
and dependency evidence remain complete
and unchanged; promotion does not infer identities or graphs from filenames.
The finished BOM is schema-validated and its inventory hashes, references and
provided Operator identity are checked against the actual product.

The only changed archive members are `package.yaml` and
`metadata/sbom.cdx.json`. Package id/kind/runtime, defining owners, root types,
ordered membership and resource declarations are retained. All other members,
including every JAR, inner descriptor, authoritative renderer entry and helper,
remain byte-identical. Every resulting product is revalidated and those bytes
are compared member by member with bounded buffers before publication; expanded
component-content maps are not retained. This proves metadata and byte
preservation; arbitrary executable content can still make its own version
assumptions. Promotion is not behavioral qualification.

Source bytes are snapshotted with a 64 MiB ceiling and left untouched. The output
parent must exist; the `.zip` destination must not exist, including symlinks.
The service writes a private sibling temporary ZIP, validates it completely,
then removes its temporary source workspace before atomically moving the ZIP
into place. No fallible temporary-file cleanup remains after successful publication. An error before publication leaves no
partial destination. Concurrent writers to the same output are unsupported.
Fixed source bytes and target version produce identical output ZIP bytes;
outer member order and timestamps are canonicalized. This does not promise
identical compressed bytes across different JDK implementations.

Success writes one JSON object followed by a newline to stdout:

```json
{"kind":"application","id":"example-service","version":"1.2.0","archive":"/absolute/release.zip","sha256":"<actual complete ZIP SHA-256>"}
```

Quiet does not suppress this result. Diagnostics use stderr; failure uses the
[exit-status catalog](../reference/exit-status.md) (argument syntax errors remain 2). There is no upload,
publication, GitOps edit, lock refresh or nested CLI call.

## Exact Operator requirements and thin compile metadata

Promotion preserves Application `provided.operator` requirements and their BOM
component exactly. An Application requiring `ops:3.2.0-rc.1` cannot consume
promoted `ops:3.2.0`. A compatible Application must explicitly select the latter
contract before it is built; promotion never retargets that requirement. Images,
workloads, thin JARs, Maven/Gradle projects and Application/Operator versions
remain independently owned.

The outer release designation and the version embedded in the immutable thin
owner JAR have separate responsibilities.

- The plugin generates thin `version` from the actual compile-artifact identity
  (its matching thin publication, or project identity when unpublished). Package
  `packageVersion` does not change that resource or the component's SBOM identity.
- An Operator producer checks a present thin descriptor's id and Environment type
  against its outer Environment role. An Application producer checks its required
  Operator id against the selected thin descriptor and checks that descriptor's
  Environment type exists in its exact declaring compile JAR. These checks read
  resources; they do not load the selected classes or claim ABI equivalence.
- Application `provided.operator.version` independently declares the exact outer
  product it needs. Ordinary Runtime pair selection enforces that requirement.
  Producer evidence and BOM retain the original resolved compile dependency
  coordinate/version; no Final component compilation is claimed.

Thus an Operator Package `3.2.0-rc.1`, whose thin artifact is `2.4.0`, can be
promoted to `3.2.0` without changing that JAR. A newly built Application can
explicitly require outer `3.2.0` while compiling against the same unchanged
`2.4.0` JAR. An Application still requiring outer `3.2.0-rc.1` is rejected against
Final, including after its own metadata promotion. No aliases, automatic
requirement retargeting, ABI fingerprints or compatibility registry are involved.

## CI release journey

1. Build and qualify an Operator candidate with the normal published Gradle
   Package plugin, for example the external example's
   `-PoperatorPackageVersion=3.2.0-rc.1`. Promote it with target `3.2.0` and retain
   both products/evidence. Its compile JAR and thin metadata stay `2.4.0`.
   Build the Application explicitly requiring this Final Operator
   (`-PrequiredOperatorVersion=3.2.0`, also the example default), against that
   unchanged thin artifact. Qualify the resulting candidate using ordinary CLI
   resolve/render with the promoted Operator.
   For example the external Application producer under
   `integration/external-producers` accepts
   `-PpackageVersion=1.2.0-rc.1`; its project/JAR version remains `9.0.0` and its
   explicit Operator requirement remains `example-ops:3.2.0`.
2. Retain the qualified candidate ZIP and its qualification evidence. Run the
   command above with target `1.2.0`; retain the resulting ZIP and JSON digest.
   Repeat into a different new output and compare ZIP bytes when qualifying a
   release environment. Qualify any executable version assumptions separately.
3. Transfer/publish that complete ZIP through the release pipeline's existing
   distribution system. ScHelm promotion performs no transport.
4. In a separately reviewed consumer change, explicitly update
   `applicationPackage.version` and `location` in `schelm.yaml`. Replace the old
   lock selection/pin deliberately using the normal resolve/review workflow;
   promotion does not modify either file. Review the exact new full-ZIP digest
   in `schelm.lock` against the command result and run ordinary `render`.
   Renaming a candidate ZIP to a Final filename fails intrinsic version checks;
   retaining a candidate's digest for promoted bytes fails content verification.

CycloneDX generation/verification and this service remain in producer tooling
`packaging/sbom`. The CLI depends on that published tooling for its explicit
producer operation. API, runtime, renderer and target modules do not depend on
CLI execution, CycloneDX tooling or a new resolver. Ordinary rendering retains
its existing complete-product verification and dependency boundaries.

The CLI's runtime constraints align the Jackson 2.23 family across the KlumAST
Jackson adapter, descriptor and rendering consumers, and the XML support
introduced through CycloneDX. Standalone Runtime and API publications carry the
ordinary Jackson BOM and use the same provider line. The paired qualification
checks these publications through Maven and the CLI's combined classpath.
