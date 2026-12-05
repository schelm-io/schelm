# C2 public reassessment pilot

The [C2 workflow](../../.github/workflows/c2-reassessment.yml) is manually
dispatched from the engine repository's default branch. The existing product
qualification and [C1 reassessment](security-inventory.md) remain independent.
Advisory matches are advisory only. The assessor reads archives and
inventories as data. It does not execute the CLI, Models or Scripts.

## Prepare one qualified input

The pilot selects the contained CLI JAR from the [qualified #22
distribution](https://github.com/schelm-io/schelm/pull/22), produced at
engine `6df664235c86f894048e280e30cb58bcd4778951` with manifests
`5e82caf448dab9dd88653c64521691fb48894563` as the qualification companion.
The JAR's SHA-256 is
`c3ee0f228954c70893d326759e72305ca863da6043ec95acc0b3538e9ea0d439`.
The distribution tarball has its own digest
`a5207dec2959e7bd1076e6a49f743a72ad41fa13d8f30f446c49de8ded19694f`
and is not part of the pilot bundle.

Before dispatching `prepare`, record redistribution clearance for the exact
shaded JAR, including the Logback/source-delivery boundary. A maintainer can
then set `SCHELM_C2_BINARY_UPLOAD_APPROVED_SOURCE` to the exact engine SHA
above. The preparation job checks this variable before building or uploading.
The normal assessment-data approval covers the inventory and report. This
separate variable controls retention of the binary in public Actions storage.

Preparation checks out the pinned producer once, uses the Java 21 locked
Wrapper and generates its standard C1 inventory. The JAR must match the
qualified digest before upload. This focused build reproduces the selected
bytes. Existing #22 qualification establishes the product baseline. The
binding's companion field is an assertion, and neither the workflow origin
checks nor the hashes authenticate build provenance.

The prepared Actions artifact contains exactly `artifact.jar`,
`inventory.cdx.json` and `binding.json`. Record the artifact ID, Actions ZIP
digest and expiry from the preparation run. That ZIP digest and the C1 JAR and
inventory digests describe different bytes. The uploaded inventory and its
binding belong to that single preparation. Repeated generation may produce
different inventory bytes.

## Reassess and notify

Dispatch `product` with the exact preparation artifact ID. C2 checks the
artifact's repository, workflow, event, branch, successful preparation,
expiry, archive digest and member set. C1 verifies the binary and inventory
digests and source assertions before the scan. The reassessment has no Java
or Gradle build step. Its cold Trivy cache records fresh-feed time, unpacked DB
bytes and assessment wall time. GitHub records job runtime and retained
artifact size. A later cache policy needs measurements from the hosted pilot.

Public output is limited to `report.json` and the verified
`inventory.cdx.json` when available. The versioned report records status,
scope, digest binding, feed identity, recognition and role-aware,
all-severity public advisory facts. The only supplemental publisher input
is the checked-in public Apache Commons Text advisory row. C1's raw working
directory, copied publisher file, local paths and errors are outside the
upload. Confidential discoveries, actual host information and internal
triage use [private vulnerability reporting](../../SECURITY.md).

- Complete product reports use `c2-complete-product`. They are kept
  separately from incomplete attempts. C2 compares the current report with
  the newest retained matching binding among the five most recent artifacts
  of that name from trusted workflows that concluded successfully. A
  complete report stays available as assessment evidence after a notifier
  failure. It cannot suppress the next notification. A first assessment with
  matches or a material set change produces one notification. Feed timestamps
  and ordering changes do not. Without a comparable successful run, C2 uses
  an empty baseline.
- C1 incomplete results produce a structured `incomplete` report. Setup,
  retrieval or execution failure can produce `execution-failure`, or leave
  no usable report. The notifier also checks the assessment job result to
  cover failure before C2 could write results. Failed attempts cannot replace
  a complete baseline.
- Notifications go to [pilot issue #23](https://github.com/schelm-io/schelm/issues/23)
  and mention `@pauxus`. The comment contains the fixed outcome wording,
  optional occurrence count and workflow run link. Reserve the issue for
  pilot reports and receipt acknowledgements. The issue-write job receives
  only the assessment status and count and has no access to the downloaded
  subject.

Use new manual dispatches for the delivery controls. `advisory-control`
retrieves an already published Apache Commons Text 1.9 JAR with its own
digest-pinned narrow fixture inventory and public advisory. It exercises
[the disclosed CVE-2022-42889](https://commons.apache.org/proper/commons-text/security.html)
through the same C1 assessor and notifier. The control says nothing about
the qualified CLI. `failure-control` deliberately leaves no C1 summary
and exercises the same notifier and failure status. After separately
authorizing the operating test, inspect both actual issue comments and ask
Stephan to acknowledge receiving each notification. A published comment
alone establishes only that GitHub accepted the write.

## Retention and coverage

Input and output Actions artifacts request 30 days of retention, subject to
repository limits. The operator owns active input renewal and records its
successor ID and digests before expiry. An expired or deleted input fails
retrieval. Prior complete reports stay available until their own expiry or
deletion. Keep material changes and triage links according to the agreed
pilot policy. Results from unchanged manual runs expire automatically.

This pilot detects failures after a trusted manual assessment starts and the
notifier can run. It cannot notify for a dispatch that never started, a
canceled workflow whose notification job never ran, or an unavailable
notification service. Use the workflow run status to inspect those cases.
Periodic operation would require confirmed receipt, agreed cadence and
retention, and an independent signal for a missing run. Cadence remains a
maintainer decision.

C1's existing coverage limits apply, including upstream-shaded identities
absent from the BOM and host-selected external providers. The controlled
advisory tests are separate from product acceptance and Renovate enrollment.
