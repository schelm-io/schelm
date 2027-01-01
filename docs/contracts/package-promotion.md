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
The finished BOM is schema-validated. Its inventory hashes, references and
shared contract identities are checked against the actual product.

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

## Exact shared contracts and compile artifacts

Promotion preserves shared contract requirements, Operator offers, original JARs
and their BOM identities and dependency edges.

The outer release designation can advance independently of the bundled JAR
versions and their SBOM component identities. For example, an Operations Package
`3.2.0-rc.1` can promote to `3.2.0` with its Environment JAR still at `2.4.0`.
Operations can select the promoted Operator for an existing Application with a
new reviewed lock when it offers the exact original shared JARs that Application
requires.

## CI release journey

1. Build and qualify an Operator candidate with the normal published Gradle
   Package plugin, for example the external example's
   `-PoperatorPackageVersion=3.2.0-rc.1`. Promote it with target `3.2.0` and retain
   both products and their evidence. Its Environment JAR stays at `2.4.0`.
   Select the promoted Operator in Operations and qualify it with the existing
   Application using ordinary CLI resolve and render.
   For example the external Application producer under
   `integration/external-producers` accepts
   `-PpackageVersion=1.2.0-rc.1`; its project/JAR version remains `9.0.0`.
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
   in the selected role’s stage pin against the command result and run ordinary `render`.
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
