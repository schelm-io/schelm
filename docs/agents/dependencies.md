# Gradle dependency policy

Use Java 21 and each build's checked-in Gradle 9.7.1 Wrapper. The
[validation guide](validation.md) describes the isolated Maven repository for
finished ScHelm publications. The builds retain separate settings and lockfiles,
including examples and Java consumers that resolve those publications.

## Version policy

The engine catalog distinguishes the compiler and publication trains from
the independently updatable CLI runtime graph. Gradle's rich versions set the
allowed ranges in private configurations. Strict lockfiles record the exact
selected versions.

| Scope | Policy |
| --- | --- |
| CLI picocli and Logback | Patch updates in the qualified 4.7 and 1.6 lines, starting at 4.7.7 and 1.6.8 |
| CLI Jackson and SLF4J | Ordinary BOMs with bounded 2.23 and 2.0 ranges, starting at 2.23.0 and 2.0.20. The BOMs own module versions. |
| CLI SnakeYAML | Transitive constraint for the 2.x line, starting at 2.5 |
| Engine API, Runtime and Renderer publications | Ordinary BOM imports publish explicit provider floors. The API keeps a direct runtime Databind dependency for Maven mediation. The Jackson and SLF4J modules take their versions from those BOMs. |
| KlumAST, Groovy and Spock | Deliberate coordinated changes. KlumAST convention and Schema requests, marker and implementation locks, BOM, compiler, Schema/runtime modules and qualification assertions must advance together. The Spock artifact and Groovy compiler are a qualified pair. |
| Gradle Wrapper, Spotless and Shadow | Explicit build-tool changes require checking plugin compatibility with the Wrapper, artifact assembly and source attribution. Plugin transitive versions remain in native script locks. |
| Other publication and tooling inputs | Commons Compress reads untrusted ZIP structures as part of the Package contract. CycloneDX validates the supported inventory/schema format. Their declarations change with an explicit compatibility review. Published SnakeYAML requests retain the existing API/runtime mediation floor. |

The producer POMs publish declared dependencies and concrete ordinary BOM
imports. Maven cannot resolve a version range in a BOM import. Gradle's
runtime publication mapping also retains strict/rejected version semantics
from rich declarations in module metadata. Keeping bounded ranges in private
graphs allows lock-only updates while leaving downstream version selection
to the existing publication contract. Advance a published provider floor
deliberately and qualify the resulting consumer and Package graphs.

Independent authoring builds declare versions for their own build boundary.
Keep deliberate fixture inputs, including the inherited older compiler and
unavailable dependencies. Advance the engine modules and plugin markers as
one train. Manifests and engine retain separate publication versions and
qualify a particular pair.

## Maven consumer check

The paired qualification runs this check after the engine publishes to its
isolated Maven repository. It can also be run directly with Java 21.
The checked-in Maven Wrapper pins Maven 3.9.11 and verifies the distribution
ZIP against its SHA-256 on first use. Bootstrap needs network access,
`unzip` and either `sha256sum` or `shasum`. Set `MAVEN_USER_HOME` to an empty
directory to exercise a clean wrapper bootstrap.

```sh
bash qualification/check-published-maven.sh "$repo"
```

Maven resolves the finished API, Runtime and Operator Schema POMs with
ordinary mediation in a separate temporary repository. The expected
provider version comes from the API runtime's committed Jackson BOM lock.
The probe checks the actual class versions and JARs, and qualification
records its elapsed time in the boundaries log.

## Refreshing a lock

1. Use a Java 21 shell and populate an isolated Maven repository using the
   normal publication order in the [validation guide](validation.md).
2. In each affected build, run its wrapper and the `dependencies` tasks for
   affected projects. For an update permitted by policy, add
   `--update-locks group:module`. Include the related modules when a BOM
   moves as a family. Use explicit task paths such as `:schelm-runtime:dependencies` for
   subproject locks. Root and subproject lockfiles belong to their respective
   project directories. After a dependency declaration changes, use
   `--write-locks` on the affected projects to regenerate their complete
   lock state. Resolve the CLI's `gitOpsFixtures` configuration after the
   fixture ZIPs have been published.
3. Review the selected versions, all changed lock entries and any `FAILED`
   edges in the report. Resolve the actual configurations through the normal
   build tasks without a lock write flag. Check source and publication
   metadata and run the applicable qualification with the same isolated
   repository. Commit the declarations and affected locks together.

For example, refresh the CLI's picocli selection after publishing the
qualification fixture ZIPs:

```sh
./gradlew "-Dmaven.repo.local=$repo" :schelm-cli:dependencies --update-locks info.picocli:picocli
./gradlew "-Dmaven.repo.local=$repo" :schelm-cli:shadowJar
```

Project configurations use strict locking. Buildscript classpaths use native
`buildscript-gradle.lockfile` state through the pre-project settings hook.
This covers external project plugin markers, their implementation and
transitive dependencies, including the KlumAST marker and implementation.
Use `buildEnvironment --write-locks` after a plugin declaration change and
check the resulting graph. Retain the explicit plugin version declarations
because the script classpath can resolve when its lockfile is missing. Keep
script lockfiles that record external components. Core-only script
classpaths and the local version catalog can generate empty files. There
are currently no settings plugin requests. Paired qualification rejects
working-tree changes to committed script locks in either checkout. The
existing classpath guard also requires a nonempty native lock for every
external plugin classpath it observes. Commit intentional lock updates
before invoking the paired qualification. Copied and deliberate
graph-mutation fixtures retain their own qualification paths.

The standalone private-closure fixture intentionally constructs alternate
versions, variants and classifiers. The external producer and author-test
fixtures run their normal graphs with project locks and exercise deliberate
graph mutations without those project locks. The separate unavailable
`workload` graph is excluded from locking and stays outside normal
assembly. Copied qualification probes that create new build scripts own their
own explicit plugin and dependency inputs.

Gradle lockfiles pin versions. The Wrapper distribution checksum and the
existing attribution and qualification checks cover their respective byte
boundaries. Gradle dependency verification can check external artifact
checksums, including plugin artifacts. The paired build supplies exact Engine and Manifests coordinates. Native locks
keep third-party selections fixed while those exact ScHelm build inputs vary
with the selected pair. A repository-wide verification policy needs
provenance for the checksums of finished publications.

## Renovate pilot

The engine's [Renovate configuration](../../renovate.json) sets a Monday
06:00–11:00 Europe/Berlin window and caps open bot PRs at two. It batches
routine Gradle, SHA-pinned GitHub Actions and Python validation updates by
purpose. A designated maintainer owns review and qualification of update
PRs. Automatic merge is disabled.

- Approve the separate Gradle lockfile maintenance proposal in the Dependency
  Dashboard. Renovate runs the checked-in Gradle Wrappers to refresh project
  and buildscript locks within Gradle's declared policy. Keep lockfile-only
  changes to private resolution separate from deliberate changes to published
  floors. Review the resolved graphs, including BOM alignment, and CLI
  attribution when the shipped closure changes.
- For native lockfile maintenance, the runner needs permission to execute the
  checked-in Gradle Wrapper under Java 21 and an isolated Maven repository
  populated for the exact engine and manifests pair. Use the existing
  publication order in the [validation guide](validation.md), then point
  the runner's Gradle subprocesses at that repository with
  `maven.repo.local`. An empty repository cannot resolve the ScHelm
  plugin markers used by independent builds. Approve the proposal once
  the runner has these inputs. Verify that every supported build resolves
  its required configurations and regenerates the expected locks. Gradle dependency
  reports can contain failed edges even when the command succeeds. Keep the
  documented unavailable workload and other negative fixture inputs intact.
- Use the Dependency Dashboard for Gradle Wrapper, Maven Wrapper, major and
  other policy-sensitive proposals. Verify Wrapper distribution URLs and
  checksums, and any changed scripts and Wrapper JARs. Run the affected
  Gradle checks or the [published Maven consumer check](#maven-consumer-check)
  on the exact candidate head. The dependency plugin version in the Maven
  check script is maintained by the same owner. Review it alongside the
  Maven toolchain and rerun the consumer check after a plugin update.
- Approve KlumAST only after the compiler, runtime and plugin train is
  available at the same version. Complete any missed declarations, Java
  defaults and qualification assertions in the same PR. Review Groovy and
  Spock proposals independently of the KlumAST release cadence. Align the
  Groovy catalog and convention DSL requests and check the Spock variant
  against the selected compiler. Preserve the inherited-baseline fixture.
- The dependency-update owner reviews Java and GitHub runner changes when
  upstream releases, support changes or security advisories warrant them.
  Use a focused PR and verify the Java 21 build and qualification contract,
  Wrapper compatibility and the hosted toolchain on the proposed runner.
- For an urgent alert, the owner opens a focused fix outside the weekly
  window and defers any duplicate routine PR. Identify the affected selected
  component and its owning declaration or BOM, verify the fixed version in
  the affected closure, and qualify the remediation. Record an owner and
  review date for deferrals.

Operational activation requires maintainer approval for engine enrollment,
runner permissions and artifact inputs. Confirm that independent scanning of
resolved dependencies or shipped artifacts delivers a test notification to
the assigned triage owner before enabling the pilot. Check that the owner can
route findings tied to the selected graph or artifact digest, including
upstream advisories that the scanner missed. Review coverage and feed
freshness before relying on the reports.

On the first authorized hosted run, verify the Dashboard gates, weekly
grouping and PR limits, Actions lookup and SHA/tag preservation, and Wrapper
checksums. Exercise native lock generation with the prepublished isolated
repository and inspect project and buildscript locks and resolved graphs
before accepting the first batch. Qualify changes through the applicable
existing checks on the exact candidate head.
