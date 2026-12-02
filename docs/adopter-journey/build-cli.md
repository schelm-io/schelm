# Build the CLI locally

Start from one ScHelm checkout and record `git rev-parse HEAD`. Use Java 21 for
the shell and the builds (`java -version`). On macOS, for example, select it
with `export JAVA_HOME="$(/usr/libexec/java_home -v 21)"` and use that JDK's
`bin/java`. Use the equivalent JDK selection for your platform.

Use the engine root Gradle Wrapper. The current source
baseline uses Groovy 5.1.3 and public KlumAST 4.3.0-m.1; check the
[validation guide](../agents/validation.md) when updating the checkout.

## Build the executable

Run this block from the repository root. It reserves a separate Maven repository for subsequent Supplier/Application builds. The CLI itself uses root project dependencies and the ordinary Gradle cache.
Initial public dependency downloads can require network access; these commands
do not contact Kubernetes or build the existing Helm Chart.

```bash
set -e
schelm_checkout="$(pwd)"
schelm_adopter_maven="$(mktemp -d "${TMPDIR:-/tmp}/schelm-adopter-maven.XXXXXX")"

./gradlew :schelm-cli:shadowJar

schelm_cli="$schelm_checkout/modules/cli/build/libs/schelm-cli.jar"
java -jar "$schelm_cli" --help
java -jar "$schelm_cli" --version
printf 'ScHelm Maven repository: %s\nCLI JAR: %s\n' "$schelm_adopter_maven" "$schelm_cli"
```

Use the same `-Dmaven.repo.local` path for every dependent producer build; do not
publish concurrent experiments into a shared SNAPSHOT repository. The temporary
repository is not a product setting or permanent installation: choose a durable
local location instead if the experiment must survive temporary-file cleanup.

This builds the executable and its prerequisites. It does not build the concrete
maintained target library, Application/Operator product ZIPs or demo checkouts,
run tests, or establish full qualification. The complete
[qualification path](../agents/validation.md)
also builds those examples and requires its documented Python, kubeconform and
Keycloak-schema inputs. The CLI build above does not require those test tools.

## Use the CLI with finished Packages

Prepare the [producer artifacts and checkout](package-authoring.md) first. The
variables below extend the preceding shell session; substitute your experiment's
absolute checkout path and keep generated output separate from authored input.

```bash
schelm_gitops=/absolute/path/to/adopter/gitops
java -jar "$schelm_cli" resolve "$schelm_gitops"
java -jar "$schelm_cli" render "$schelm_gitops" -e test -o "$schelm_gitops/rendered"
```

Review the generated `schelm.lock` before treating it as the selected product
baseline. `resolve` with an existing lock compares local path/file-URL Packages
to their reviewed pins, even if `.schelm` already contains a valid cache. Rebuilding
under the same path/id/version therefore produces a clear digest conflict.
To deliberately adopt the new bytes, keep the old lock in version control and run:

```bash
rm "$schelm_gitops/schelm.lock"
java -jar "$schelm_cli" resolve "$schelm_gitops"
git -C "$schelm_gitops" diff -- schelm.lock
# Review and commit the new pins before rendering the new baseline.
```

Keep `.schelm`; deleting the whole cache is unnecessary. Do not edit content
digests to hide a mismatch. Both selected products must validate before the new
lock is created. On failure, restore the reviewed lock from version control.
`render` verifies consumed cache/prepared bytes against the lock and does not
check the source for newer bytes. It remains the pinned offline replay operation
when a local source has changed or is unavailable and the cache is valid.
`resolve` fails on missing/unreadable local sources with replay advice; with a cold
cache, render also needs the original pinned bytes. HTTP(S) locations may reuse a
verified cache in either command; source freshness is local-only. See the full
[resolution contract](../contracts/package-distribution.md).

Directory output replaces the entire selected generated directory. Keep Models,
Chart inputs, baseline manifests and feedback outside it. The output parent must
exist. Diagnostics go to stderr; directory mode has no successful stdout payload.
The [CLI reference](../../modules/cli/README.md) owns current
options, error codes and publication behavior.

## Editor schemas

After resolving and reviewing the lock, export the selected packaged authoring
resources into the generated `schemas/` directory:

```bash
java -jar "$schelm_cli" schemas "$schelm_gitops"
```

This operation uses only the verified pinned cache, without retrieving sources or
evaluating Models. Changed or unavailable local sources do not select newer
schemas; deliberately re-pin through `resolve` first when adopting a rebuilt
Package. Keep authored inputs outside the generated directory, which the command
replaces in full. See the [CLI reference](../../modules/cli/README.md)
for declared schema selection and Model modelines. Generated input schemas aid
authoring; ordinary Model validation still runs when ScHelm loads the input.
