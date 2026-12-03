# Gradle dependency policy

Use Java 21 and each build's checked-in Gradle 9.7.1 Wrapper. The
[validation guide](validation.md) describes the isolated Maven repository for
finished ScHelm publications. The builds retain separate settings and lockfiles,
including examples and Java consumers that resolve those publications.

## Version policy

The root version catalog contains the engine's Groovy, KlumAST and Spock lane
and the CLI's allowable picocli patch range. The upstream Jackson BOM aligns
the provider family, and the API keeps a direct runtime Databind dependency
for Maven mediation. A KlumAST train change needs
explicit review across the plugin requests, libraries and qualification
assertions. The existing public Klum conventions supply the Groovy and KlumAST
BOMs to the projects that use them. SLF4J uses its upstream BOM so the CLI API
and JUL bridge move together. Spock and its JUnit platform use the upstream
constraints selected by the qualified Spock variant.

Independent authoring builds declare versions for their own build boundary.
Always advance the engine modules and plugin markers as one train. Manifests
and engine retain separate publication versions and qualify a particular pair.

Library publications describe declared dependencies and imported BOMs. The
project and script lockfiles record local resolution and are excluded from
publication. A normal Gradle platform lets downstream builds participate in
version selection. Packages still derive their inventory and provider
requirements from their own resolved inputs.

## Maven consumer check

After publishing the engine to a new isolated local repository, run this check
with Java 21 and Maven on PATH.

```sh
bash qualification/check-published-maven.sh "$repo" 0.1.0-SNAPSHOT 2.22.4
```

The check uses the API, Runtime and Operator Schema POMs from the finished
publications. It observes the actual Jackson classes and JARs on each ordinary
Maven classpath. Update the expected Jackson argument when qualifying an
intentional provider version change.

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
are currently no settings plugin requests.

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
