# Artifact inventories and advisory reassessment

Use the producing checkouts' Java 21 Wrappers and Python 3.11 or newer. The
engine supplies an opt-in Gradle init script for both repositories and the
standalone Package builds. Use clean Git checkouts and an isolated Maven
repository. Publish the prerequisites in the [usual order](validation.md).
The CycloneDX Gradle plugin and its strict lock live in a separate tooling
build. Ordinary product builds and publications keep their own classpaths.

With `engine`, `manifests` and `repository` set to absolute paths:

```sh
inventory="$engine/qualification/security/inventory.gradle"
engine_rev=$(git -C "$engine" rev-parse HEAD)
manifests_rev=$(git -C "$manifests" rev-parse HEAD)
engine_version=$("$engine/gradlew" -p "$engine" -q :printVersion)
"$engine/gradlew" -p "$engine/qualification/security/tooling" prepareInventoryTooling
"$engine/gradlew" -p "$engine" -I "$inventory" securityInventories
"$manifests/gradlew" -p "$manifests" -I "$inventory" securityInventories \
  "-Dmaven.repo.local=$repository" "-PschelmQualificationEngineVersion=$engine_version" \
  "-PsecurityCompanionRevision=$engine_rev"
for example in reference-operator order; do
  producer="$engine/examples/$example"
  "$producer/gradlew" -p "$producer" -I "$inventory" securityInventories \
    "-Dmaven.repo.local=$repository" "-PsecurityCompanionRevision=$manifests_rev"
done
```

The task prints the retained subject directory under its project's
`build/security-inventory/`. Keep its three files together. The standard
CycloneDX 1.7 plugin validates its direct BOM and fails on schema errors.
The task retains the generated JSON byte for byte. Packages
keep their original embedded BOM after ordinary assembly verification.
`binding.json` holds the SHA-256 digests of the finished JAR or ZIP and
`inventory.cdx.json`, along with the producing checkout revision. The
optional `companionSource` is explicitly **asserted**. Its Git SHA identifies
the caller's intended pairing. To establish a publication association,
retain separate evidence from the isolated producer and consumer runs
that matches the actual selected publication bytes to the producing revision.
Keep the binding with its inputs in trusted storage. These are integrity
records without authenticated provenance.

The CLI distribution uses the same shaded subject. In the complete
qualification output, match the CLI distribution check's `containedJar.sha256`
to the shaded subject's `artifact.sha256` in `binding.json`. The distribution
check verifies the embedded JAR bytes against the producing build's
`shadowJar` output and records the outer tarball digest alongside that JAR
digest. Retain the distribution qualification record with the shaded subject
when reviewing a finished archive.

| Subject | Inventory scope |
| --- | --- |
| Shaded CLI | The standard Gradle BOM describes the resolved runtime closure. The opt-in task compares Shadow's actual selected inputs against that closure. The detached binding identifies the finished JAR. Upstream-shaded components, including previously inspected components inside Woodstox, remain outside routine recognition. Recheck that coverage when shading inputs change or before the first public release. |
| Engine and manifests thin JARs | The producer's resolved runtime requirements. The host can select different versions. Platform BOMs are dependency constraints (`type=pom`) with no shipped JAR and are outside the required runtime recognition set. |
| Gradle plugin implementation JAR | The plugin project's Gradle runtime resolution. Local files from the Gradle distribution such as `localGroovy()`, the host Gradle API and separately selected tooling are outside this Maven inventory. The engine tooling JAR has its own inventory. |
| Application and Operations Packages | The exact embedded BOM covers the bundled members and declared external requirements. Assembly verification checks its schema and member evidence. |

Compilation, annotation processing, tests, buildscript, CI, host JDK,
plugin markers and alternate classifiers are outside this first slice.
A scanner's advisory result is limited to the identities and versions in scope.

## Reassess retained subjects

Use Trivy 0.76.2 and a dedicated cache directory. Keep an array of active
publisher findings in a private file. Each entry supplies an exact Maven
`purl`, an `aliases` array of advisory identifiers, `severity` and a publisher
`source` URL. Supply `[]` after triage confirms there are no known unresolved
publisher matches to carry forward.

```sh
python3 qualification/security/reassess.py "$new_private_output" \
  "$cli_subject" "$manifests_subject" "$application_subject" "$operator_subject" \
  --cache "$private_trivy_cache" --publisher-evidence "$private_advisories"
```

The runner verifies artifact and BOM digests before touching the database. It
keeps Trivy's version and binary digest, vulnerability DB metadata and digest,
raw all-severity reports, package recognition and role-aware findings in the new
output directory. A Maven PURL recognized by Trivy can match several BOM
references, each of which keeps its own role. Use raw archive recognition
separately after changes to shading or assembly. Ordinary SBOM reassessment
downloads only the vulnerability DB. A `--cached` run uses the given snapshot
and still requires its update time to be within 24 hours and its next refresh
time to be in the future.

- `no-advisory-matches` reports full recognition in the agreed scope and zero
  consulted feed or publisher matches. It exits 0.
- `matches-requiring-triage` retains advisory version matches by occurrence and
  exits 0. For external requirements, confirm the host's actual loaded version
  and class source before making a deployment applicability decision.
- `incomplete` reports invalid evidence, stale feeds, scanner failure or missing
  recognition in `summary.json` and exits 1.
- An execution failure can leave no usable report, for example when the output
  directory already exists or the disk cannot be written. The command exits
  nonzero. Any future monitoring must notify its owner of both incomplete
  reports and failed executions with an absent or unreadable report.

Run the offline regression tests independently with
`python3 -m unittest discover -s qualification/security`. The usual product
qualification runs them before the product builds. The tests use synthetic
scanner input and require neither Trivy nor a network connection.

The [manual public C2 pilot](public-reassessment.md) documents the separate hosted workflow.

## Operating proposal

Run the command daily against the unchanged active subjects, refresh the
feed, and notify a designated private Hive/security triage owner of new or
materially changed matches and incomplete or failed assessments. Keep all
severities. Retain each active subject and binding for its supported life in
existing private storage. For an initial trial, keep ordinary raw runs and
superseded subjects for 30 days and retain change/triage evidence for 90 days.
Preserve open triage evidence and positive controls while they remain relevant.
A private GitHub Actions artifact or an existing private file store can retain
these directories. Retrieval should reconstruct the three-file subject and
pass binding and recognition checks before the retained copy is relied on.

Cadence, owner, notification destination, retention and any hosted path need
maintainer confirmation. Operational alerting also needs proof of detection
and delivery to the named owner.
