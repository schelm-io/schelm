# Complete artifact directory publication

The selected destination is entirely generated output. After success it contains
exactly the finished artifacts and their parent directories. Previous files,
manual edits and extra directories are replaced. Empty snapshots produce an
existing empty destination. No inventory or file ownership metadata is written.

`ArtifactPublisher.publicationPaths(directory)` returns an immutable, normalized
plan for the destination and its reserved staging/backup siblings. Planning does
not read or modify the filesystem and does not require an existing parent. Hosts
can check their input boundaries against this footprint before construction. The
CLI checks all three paths against its checkout and `.schelm` materialization,
including ancestor collisions and filesystem aliases. The generic publisher has
no checkout-specific policy.

`new ArtifactPublisher(directory)` starts a directory-output command. It uses the
same path plan, resolves the existing parent to a real directory, checks the
publication area and clears leftover staging **before rendering**. `publish(snapshot, requiredChecks)` then
uses the existing `ArtifactChecks` seam; VIOLATION, UNCHECKABLE and checker
exceptions block replacement. Packages must finish their own required checks
before returning a snapshot. The Java publisher needs no CLI, renderer, Model,
Kubernetes parser or content reformatting.

## Reserved siblings and protocol

For a selected destination `/parent/rendered`, reserve these exact siblings:

- `/parent/.rendered.schelm-staging`: the complete next output.
- `/parent/.rendered.schelm-backup`: the previous directory during replacement.

1. At command start, require the destination and reserved siblings to be absent
   or real directories, never symlinks/files. The parent must already exist;
   its symlinks are resolved once. Remove old staging without following descendant
   links. An existing backup blocks a new attempt with an ordinary error and
   remains untouched: inspect/move/remove it manually before retrying. Old staging
   is cleared even when a retained backup then blocks the command.
2. Render/finalize/check the snapshot. Check destinations, including consistent
   parent-directory case spellings. Recheck the area before staging. Create the
   staging directory and write all finished text as strict UTF-8 (no added BOM,
   newline changes or media-type processing). Invalid UTF-16 or filesystem
   errors here are ordinary failures. The previous destination stays unchanged; partial
   staging may remain for removal at the next command start.
3. Require the backup still to be absent before replacement. If the destination
   exists, atomically rename it to the reserved backup. Atomically rename staging
   to the destination. First publication skips the first rename. No automatic rollback is attempted.
4. After promotion, delete the backup without following descendant links. The
   destination now contains exactly the snapshot. Even empty staging is promoted.

The constructor is the explicit command-start boundary; a standalone host should
construct a fresh publisher before its rendering/preparation work, then publish
once. Output roots/staging/backup symlinks are rejected. Recursive cleanup unlinks
links inside an old directory rather than traversing their targets. New staging
contains only generated real directories and regular artifact files. One trusted
exclusive local writer is required throughout; concurrent mutation is unsupported.

## Outcomes and failure limits

Numeric meanings are owned by the CLI [exit-status catalog](../../docs/reference/exit-status.md).
The runtime exposes typed phase/state facts without process dependencies.

- Success / CLI **0**: the destination is the complete new artifact set; staging
  and backup are absent.
- Ordinary input/render/check/staging failure before replacement: the prior
  destination is unchanged. Staging can remain. Preparation does not touch backup
  or perform directory replacement.
- Any I/O failure once directory replacement begins, including backup cleanup,
  throws `ArtifactPublisher.FatalPublicationException` / CLI **20** before commit or **21** after commit. The message
  gives the actual canonical destination, staging and backup paths and failed
  operation. Retain available directories for manual inspection/recovery. The
  destination can be missing if old output reached backup but promotion failed;
  no partially written artifact is ever promoted.
- Backup cleanup failure after successful promotion exits **21**. The new
  destination is already committed and complete; backup remains (possibly partly
  cleaned). Diagnostics explicitly say `new destination is complete; backup remains`
  and retain all three paths on the typed exception (ordinary stderr omits paths). No rollback is attempted. This is not an ordinary
  render error.

## Filesystem and visibility assumptions

Use a local filesystem/provider supporting atomic **directory** renames. The
destination, staging and backup must reside on the same filesystem as their
parent; a separate filesystem mounted at the destination is outside this contract.
Both renames explicitly request `ATOMIC_MOVE`. An unsupported atomic move fails
fatally with the retained paths; there is no copy-in-place or non-atomic fallback.
Normal qualification exercises the macOS/Linux local-filesystem workflow.

Under these assumptions, each rename is atomic. Observers see a complete old
output, a complete new output, or a temporarily absent destination between the
two renames. Partially written artifacts remain in staging and are never exposed
in the destination. The two-rename sequence as a whole is not atomic: there is no
continuous visibility, process-crash recovery, power-loss durability or fsync
guarantee. After a fatal failure or killed process, inspect the three paths before
retrying: the next command deletes stale staging but never automatically consumes
or deletes a retained backup. No recovery action is inferred from which paths
exist. Git/deployment-system reconciliation is outside Schelm; this publisher
implements no per-file rollback.
