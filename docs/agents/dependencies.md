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
| CLI Jackson and SLF4J | Ordinary BOMs with bounded 2.22 and 2.0 ranges, starting at 2.22.4 and 2.0.20. The BOMs own module versions. |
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
checksums, including plugin artifacts. The development Maven repository has
mutable local ScHelm SNAPSHOTs. A repository-wide verification policy needs
an explicit treatment of those publications and provenance for trusted
checksums.
