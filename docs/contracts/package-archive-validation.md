# Package archive reader boundary

## Library mechanics and Schelm policy

The seekable [`ZipFile`](https://commons.apache.org/proper/commons-compress/apidocs/org/apache/commons/compress/archivers/zip/ZipFile.html)
reads central metadata and exposes actual entry objects. Configure ASCII,
`setUseUnicodeExtraFields(false)` and one disk through its
[builder](https://commons.apache.org/proper/commons-compress/apidocs/org/apache/commons/compress/archivers/zip/ZipFile.Builder.html).
Enumerate and validate all entries before staging files, then read each retained
entry object. Do not choose an entry through an ambiguous name lookup: the
library intentionally permits duplicates and returns the first named match.

[`ZipArchiveEntry`](https://commons.apache.org/proper/commons-compress/apidocs/org/apache/commons/compress/archivers/zip/ZipArchiveEntry.html)
provides original name bytes, attributes, flags, sizes, CRC, extra fields and
stream offsets. Those are input to Schelm's policy, not proof that a member is
safe. In particular:

- Validate the original ASCII name and its equality with the decoded name before
  applying portable path, parent-spelling and case-alias rules. Bound paths to
  1024 ASCII characters and 32 segments before regex or ancestor construction;
  a single maximum-length ZIP name must not cause quadratic prefix allocation. The library can
  normalize FAT backslashes and interpret optional Unicode name metadata; those
  conversions cannot choose a different authoritative Package path.
- Check raw external attributes for link/nonregular types regardless of the
  claimed creator platform, plus DOS reparse/device/volume flags. A Unix-only
  symlink convenience method does not cover a spoofed FAT creator or Windows
  reparse attributes. Do not read symlink contents to decide whether to accept it.
- Require the current stored/deflated methods and supported flags as well as
  `canReadEntryData`. That method reports decoding capability; it is not a
  security or resource-limit check and would otherwise enable additional codecs.
- Keep declared membership, concrete role ownership, forbidden implicit loading,
  exact class/CodeSource identity and authoritative outer text as Schelm checks.
  Preserve prepared-tree staging, bounded manifest parsing and reuse verification.

The [ZIP package documentation](https://commons.apache.org/proper/commons-compress/zip.html)
explains why a central-directory reader is appropriate; streaming local headers
alone do not provide complete attributes or reliable descriptor sizes. Library
entry enumeration still needs Schelm's duplicate and file/directory alias policy.

## Small preflight before eager readers

Neither parser can be opened blindly merely because the input file is small.
Commons eagerly constructs all central entry objects and has no ZIP entry-count
or memory-budget builder option. The Java 21 JDK reader inspected in the
assessment allocates a table from the ZIP64 advertised count before recounting
actual central entries. In an isolated `-Xmx32m` subprocess, a tiny archive
advertising 16,777,216 entries failed in `ZipFile.Source.initCEN`; Commons read its
actual six entries. This is a constructor-allocation issue, before expansion or
manifest checks could help.

Retain a narrow, bounded end-envelope guard before either eager parser:

1. Enforce the container's byte bound and inspect only the bounded end-record
   search window. Require a plausible end record whose comment reaches EOF.
2. Reject ZIP64 locators/sentinel values, multiple disks, excessive advertised
   counts and central-directory length/offset ranges outside the bounded file.
   This prevents forged metadata from driving constructor allocation. It does
   not decode central entries or attempt to validate the complete ZIP grammar.
3. Ask the JDK reader for the actual entry count, reject counts over the policy
   bound and close it before Commons constructs its entry objects. The probe
   returned 4,103 actual entries even when a normal end record advertised one.

Apply constructor preflight to inner JARs too: `JarFile` uses the same JDK ZIP
implementation. Limits checked only after its constructor do not protect against
forged inner ZIP64 counts. No ZIP64 support is introduced by the new reader.

The footer guard is the justified handwritten remainder. It replaces neither
library parsing nor actual streamed limits. A generic hand-written central/local
header validator, extra-field decoder or archive recovery mechanism is unnecessary.

## Actual workload and preparation limits

The fixed bounds are:

| Boundary | Limit |
| --- | --- |
| Complete outer archive | 64 MiB per product |
| Portable member/declared paths | 1024 ASCII characters, 32 segments |
| Outer members | 4,096 per product |
| Individual expanded member | 64 MiB |
| Expanded outer data | 128 MiB per product |
| Product descriptor or inner manifest | 64 KiB |
| Inner entries per JAR | 16,384 |
| Expanded inner data per JAR | 128 MiB |
| Combined inner-JAR entry work for selected products | 32,768 entries |
| Combined expanded inner-JAR work for selected products | 256 MiB |

Check declared values early, then charge actual bytes and entries while reading.
The combined work budget spans the selected products, so splitting a bomb across
many small JARs cannot multiply an individual-JAR allowance. Continue computing
CRC and actual size: the isolated probe found Commons successfully returned data
with a corrupt advertised CRC or understated uncompressed size. Its
[source](https://commons.apache.org/proper/commons-compress/xref/org/apache/commons/compress/archivers/zip/ZipFile.html)
confirms that `getInputStream` supplies decoding, not this integrity policy.

Whole-product pins precede extraction. No prepared product is exposed until
membership, byte integrity and relevant class/resource checks pass. Reuse checks
materialized JARs/text against the pinned archive again. None of these controls
claims authenticity of an initially selected publisher or a sandbox for trusted
Package code.

## Deliberately narrower than full ZIP-spec policing

The library reads central metadata, skips local filename comparisons and does
not require local CRC/size fields to match central fields. It tolerates some
extra-field variants and supports formats beyond the selected product policy.
Those behaviors are not automatic acceptance of an unsafe Package.

The earlier hand-written parser rejected every local/central mismatch and all
extra fields outside a small whitelist. The implementation drops those general container
consistency checks. Schelm instead validates one authoritative raw central name,
explicit membership and actual bounded data before materialization. Local names
never choose an extraction target. A complete validator intended to make all ZIP
inspection tools interpret malformed containers identically is outside this
boundary. The archive remains a conventional producer-generated ZIP; this is not
a promise of arbitrary scanner or extractor compatibility.

Do not silently drop domain regressions alongside decoder-specific tests. The
resolver suite covers pins, contracts, roles, locators, prepared-tree mutation and
inner-JAR restrictions as well as ZIP details. Preserve those requirements; replace
obsolete decoder expectations with direct assertions about safe selected output
and failed preparation. Unknown inert metadata need not acquire a bespoke parser.
