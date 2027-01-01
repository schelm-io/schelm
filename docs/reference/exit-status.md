# Process exit status

This is ScHelm's authoritative numeric process API for `resolve`, `render`,
`schemas`, `promote` and `ops`. `ExitStatus` centralizes the constants;
`ExitClassification` applies them at the CLI boundary. Diagnostics on stderr
retain finer distinctions. stdout carries only the command result (or requested
help/version). Failure diagnostics go to stderr.

| Code | Symbol | Concrete triggers and examples | Output state and retry interpretation |
| --- | --- | --- | --- |
| 0 | SUCCESS | Completed operation; requested help or version | Complete result; help/version bypass invocation Models, services and input I/O. |
| 1 | INTERNAL | Fallback when no recognized classification exists; e.g. an unowned exception/linkage/assertion failure or executable logging initialization failure | No inferred retryability or publication guarantee for an unclassified failure. Inspect diagnostics with the maintainer. |
| 2 | USAGE | Unknown verb/option, missing argument, conflicting verbosity flags, invalid `SCHELM_VERBOSITY` | Execution has not started; correct invocation. |
| 3 | CONFIGURATION | Invalid GitOps repository or descriptor, unknown or conflicting stage, blank invocation environment/output, output overlaps protected checkout inputs or a workbench creation path is already occupied; invalid promotion destination path/suffix; incomplete/conflicting/orphan/zero-match repository-authentication binding | No directory commit; inspect configuration/selection and consult its owner if inputs appear correct. |
| 4 | INPUT | Owned input selection/access reports a missing/unreadable repository document or descriptor, declared Model or checkout-data source, render-input directory or local Package source; missing/invalid/unreadable named env/file credential component | No directory commit; restore input/access before retrying. |
| 5 | MODEL | Failure during Model parsing, construction, authored conversion, lifecycle or completed-Model validation, including authored filesystem exceptions without owned source-access evidence | No directory commit; inspect Model/Schema evaluation with its owner. The status alone does not establish bad Model data. |
| 6 | PACKAGE | Package resolution/loading phase failures, e.g. missing/stale lock or cached archive; rejected Package ZIP/descriptor/membership, content pin, identity, intrinsic/Operator version; Package loading or packaged-schema failure; rejected producer RC-to-Final transition/BOM | No directory commit; inspect products, pins and the owning implementation. Do not change pins solely because of this status; re-resolving is a review action, not an automatic retry. |
| 7 | REMOTE | Retained HTTP response other than 200, 408, 429 or 5xx (including 401/403/404/redirect); typed TLS failure | No directory commit; inspect remote policy/location/trust. HTTP status remains a diagnostic detail; in-scope HTTPS Basic failures have no anonymous fallback. |
| 8 | TEMPORARY | Complete-body deadline/typed HTTP timeout, typed connection/DNS failure, observed HTTP body transport failure (including premature disconnection after partial delivery), retained HTTP 408/429/5xx | No directory commit; a bounded delayed retry may help. This is not a promise that the outage is transient. |
| 9 | RENDER | Renderer preparation/compilation/execution or renderer-owned compatibility rejection (for example Keycloak server/Environment pins), postprocessing or artifact formation, stdout cannot represent the finished snapshot | No directory commit; inspect the rendering phase with its owner. The status alone does not establish bad inputs; detailed renderer phase stays in diagnostics. |
| 10 | CHECK | Finished artifact check reports VIOLATION or UNCHECKABLE | No directory commit; fix artifacts or supply the requested validation context. No new validation engine is implied. |
| 11 | OUTPUT | Filesystem/cache/output preparation, staging/encoding or producer workspace cleanup/pre-publication I/O failure; existing promotion destination; retained backup blocks a new command | No directory commit by this invocation; partial staging/cache may remain. Inspect existing destination/staging/backup before retrying. |
| 12 | INTERRUPTED | Cooperative cancellation or interruption observed by the callable operation/HTTP transfer before directory commit | No directory commit at the supported cancellation checks. Inspect state before retrying; OS termination is separate below. |
| 13 | INCOMPLETE | `ops inspect` completed with a known declared binding or inventory blocker | Complete report on stdout. Inspect the blocking row or typed problem. |
| 14 | PARTIAL | `ops inspect` completed with pending or unverified evidence and no known blocker | Complete report on stdout. Inspect the pending evidence and use the owning validation or execution phase as appropriate. |
| 20 | PUBLICATION | Failed retirement of destination or promotion of complete staging | Fatal: destination may be absent; staging/old backup may remain. Inspect all three paths manually before retrying. No rollback attempted. |
| 21 | COMMITTED_CLEANUP | Backup deletion fails after staging successfully becomes destination | Fatal: NEW destination is complete and committed; old backup remains. Inspect/clean backup; do not treat the command as an uncommitted render or blindly rerun. |

“No directory commit” concerns Schelm's complete-directory publisher, not arbitrary
side effects of evaluated Groovy or external writers. It preserves an existing
destination as found at invocation start; an already absent destination or retained
backup is not repaired. Stale staging may be cleared at command start. Resolve may
populate a verified cache before failure; it does not refresh an existing reviewed
lock. `render`, `schemas` and the Operations workbench perform no ScHelm-owned source
retrieval or credential reads; missing reviewed locks, pins or cached archives return PACKAGE (6) with
resolve/review guidance. Producer `promote` only publishes a new ZIP at the final move, has no directory
replacement/backup phase, and performs fallible workspace cleanup before that move.
The existing exclusive-writer and filesystem assumptions still apply; see
[publication contract](../../modules/runtime/PUBLICATION.md).

## Operations inspection results

`ops inspect` returns the assessment of one admitted deployment and stage.
Exit `0` means the declared scope is satisfied. A known blocker takes
precedence over pending evidence and returns `13`. Pending or unverified
evidence without a known blocker returns `14`. All three statuses carry one
complete text or JSON report on stdout. The report marks joint preparation
and checks, imperative demand and rendering as unassessed.

An invocation that aborts during selection, source access, Model completion
or Package admission retains its owning phase status and leaves report
stdout empty. Read the [Operations inspection guide](../../modules/cli/README.md#inspect-a-deployments-declared-operations)
for the report fields and an executable example.

## Meaning of a phase status

An owned phase status identifies where failure was observed, not fault ownership.
It does not necessarily establish invalid user input or exclude an implementation
defect. For example, an unexpected NullPointerException wrapped by the Package
resolution boundary remains PACKAGE (6), rather than INTERNAL (1). Inspect bounded
diagnostics and, when inputs appear correct, consult the owning maintainer before
changing data or retrying. INTERNAL is only the fallback without a recognized
classification; it is not a separate taxonomy of programming defects.

INPUT requires evidence from an owned declared-input selection/access boundary.
The CLI checks declared Model sources before evaluation. An authored Model,
converter or lifecycle operation throwing FileNotFoundException or
FileSystemException remains MODEL (5) unless an owned access boundary establishes
otherwise. Neither an exception's type, prose nor stack frames establish source
provenance. Failures after source admission without such a fact retain the Model
phase; the original cause and the approved diagnostic/disclosure policy remain.

Declared checkout data uses the same distinction: its owned SOURCE_ACCESS fact
selects INPUT (4). Unknown/missing selections, unsupported formats, decoding and
Schema construction/validation retain the DATA_INPUTS Model phase (5). Trusted
declaration/type/LINK/JAR rejection remains PACKAGE (6). Unknown selections and
missing required selections are checked before selected source access; all source
admission completes before constructing any typed input.

The HTTP subscriber records a BODY transport failure when an admitted response
fails before completing its body. A controlled peer sends a declared length,
writes a shorter nonempty prefix, then closes; callable and fresh executable
checks verify that fact, original cause, unchanged lock/cache and previous output.
The CLI maps it to TEMPORARY (8), alongside connection failures and deadlines:
a bounded delayed retry may be reasonable for an incomplete transfer. This does
not guarantee success or rule out a persistent peer/protocol defect. TLS rejection
uses REMOTE (7) because trust/negotiation generally requires inspection; retained
HTTP response status uses the explicit table policy. File-output failures in the
body subscriber remain local I/O (11), not inferred network failures. No automatic
retry is implemented.

Promotion validates its destination independently of source Package validity:
invalid path/suffix is CONFIGURATION (3), an existing destination is OUTPUT (11),
missing/unreadable source is INPUT (4), and RC-to-Final/BOM rejection is PACKAGE (6).
Workspace cleanup and output I/O before the final move are OUTPUT (11). Standard
owned path/I/O facts suffice; the producer transaction boundary is unchanged.

## Classification precedence

Classification consumes existing failure facts; it never reparses an invocation
or Model. It follows at most 16 primary-cause nodes, with identity-cycle detection,
through owned operation/Model/Package-Script/renderer/planner/postprocessor/descriptor/verification wrappers and transparent Java
reflection, Groovy invocation, ExecutionException, CompletionException,
credential-owned and interruption/cancellation wrappers.
An arbitrary authored exception terminates traversal. Suppressed cleanup failures
are retained for an explicit JVM trace but do not select a status.

Along this bounded relevant path: fatal publication outcome wins first, then
observed interruption/cancellation, transfer facts and finished checks, then the
outermost owned operation/Model phase. Unknown failures use 1. Fatal publication
facts also select the ordinary diagnostic, so an outer input/render wrapper or
interrupted cause cannot erase the committed-state warning. Original exception
identity/cause/suppressed structure is retained internally. Credential-owned
technical diagnostics omit sensitive subtree/ancestor messages without changing
classification or the original graph; see [authentication](../contracts/repository-authentication.md).
Generic IOException never implies network, authorization or timeout; absent a
transfer fact, owned local I/O boundaries classify it as output I/O. Detailed
check statuses, renderer phases and Model diagnostics retain their current bounded
stderr contract.

## Number selection and launchers

[Picocli](https://picocli.info/#_exit_code) defaults to success 0, execution failure
1 and invalid usage 2. ScHelm retains those useful defaults, uses 1 only as unclassified
fallback, and allocates small process-specific categories rather than one number
per exception. The provisional 255 is removed directly under the PoC policy:
20/21 expose the materially different publication outcomes and stay below 126.

The [Bash manual](https://www.gnu.org/software/bash/manual/html_node/Exit-Status.html)
describes 126 for a command that cannot execute, 127 for command-not-found, and
128+signal for fatal signals. ScHelm does not allocate these values or trap OS
signals into cooperative status 12. A missing/broken Java launcher or failure
before ScHelm starts has the launcher's status, potentially 1; a status alone
cannot establish that ScHelm ran. Forced termination may interrupt filesystem
changes without a ScHelm diagnostic or state guarantee. Shell redirection/pipeline
failure is also owned by the shell; use pipefail where applicable.

[FreeBSD sysexits(3)](https://man.freebsd.org/cgi/man.cgi?query=sysexits&sektion=3)
is a historical reference for useful categories. Its current manual deprecates and
discourages the interface and calls out portability and ambiguous classification.
It is not a POSIX standard. ScHelm does not adopt its historical mail/OS table or
claim that temporary failure guarantees retry success.

## Shell/CI/GitOps example

For this Prod render, first [write and review both role pins](../../modules/cli/README.md#package-pins-and-stage-policy).
Use explicit `resolve` to restore a missing verified archive before cache-only rendering.
Capture status without losing it to `!` and keep payload separate. Retrieval status
8 belongs to `resolve`; any retry there should use bounded attempts and delay
according to the caller's own policy:

```sh
status=0
java -jar schelm-cli.jar render ./gitops -s prod -o ./generated || status=$?
case "$status" in
  0)  echo 'Complete output ready for review' >&2 ;;
  6)  echo 'Inspect Package cache/pins; run resolve and review before rendering' >&2 ;;
  20) echo 'Inspect destination, staging and backup before any retry' >&2 ;;
  21) echo 'New output committed; inspect retained backup before continuing' >&2 ;;
  *)  echo "ScHelm/launcher failed: $status; inspect stderr" >&2 ;;
esac
exit "$status"
```

Future changes to this table are CLI contract changes. There are no legacy
number mappings for previous unreleased PoC builds.
