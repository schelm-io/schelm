# Artifact inventories and advisory reassessment

Use the producing checkout's Java 21 Wrapper and Python 3.11 or newer. The
inventory tasks are opt-in. The engine provides one Gradle init script for both
repositories and the existing standalone Package builds. Use a clean Git
checkout and an isolated Maven repository for joined builds. Build and publish
prerequisites in the [usual order](validation.md).

From the engine checkout, with `engine`, `manifests` and `repository` set to
absolute paths and the required producers published to `repository`:

```sh
inventory="$engine/qualification/security/inventory.gradle"
engine_rev=$(git -C "$engine" rev-parse HEAD)
manifests_rev=$(git -C "$manifests" rev-parse HEAD)
"$engine/gradlew" -p "$engine" -I "$inventory" securityInventories
"$manifests/gradlew" -p "$manifests" -I "$inventory" securityInventories \
  "-Dmaven.repo.local=$repository" "-PsecurityCompanionRevision=$engine_rev"
for example in reference-operator order; do
  producer="$engine/examples/$example"
  "$producer/gradlew" -p "$producer" -I "$inventory" securityInventories \
    "-Dmaven.repo.local=$repository" "-PsecurityCompanionRevision=$manifests_rev"
done
```

Each task prints the retained subject directory under its project's
`build/security-inventory/`. Keep its three files together. The copied JAR or
ZIP is the finished task output. `binding.json` records the SHA-256 of both the
artifact and `inventory.cdx.json`, the producing commit, and the companion
commit supplied for paired builds. Keep bindings in trusted storage with their
inputs. The hashes provide integrity checks against that retained record.

| Subject | Inventory scope |
| --- | --- |
| Shaded CLI | The locked runtime JARs actually selected by Shadow, checked against attribution and finished class bytes, plus inspected components already shaded into Woodstox. Original input hashes identify the shading inputs. The root hash identifies the finished CLI. The Woodstox input pin asks for a fresh inspection when its bytes change. |
| Engine and manifests thin JARs | Producer-resolved runtime requirements. Components identify the selected variant's coordinates. The host can select different versions. |
| Gradle plugin implementation JAR | The plugin's runtime resolution. Gradle's bundled Groovy and companion files supplied by `localGroovy()` are listed separately from identified Maven artifacts. The Package plugin's separately resolved tooling is represented by the engine's tooling JAR inventory. |
| Application and Operator Packages | A copy of the exact embedded CycloneDX BOM after ordinary assembly verification, including bundled members and declared external requirements. |

Compilation, annotation processing, tests, buildscript and CI inputs are
outside these runtime inventories. Artifactless platforms are listed as
resolution constraints. The Gradle plugin markers, alternate classifiers,
bootstrap, host Gradle and JDK closures, and recursively shaded content beyond
the inspected Woodstox input are outside this first slice.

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

- `no-advisory-matches` means the agreed Maven scope was recognized and the
  consulted feed and publisher input supplied zero matches.
- `matches-requiring-triage` retains applicable version matches by occurrence.
  For external requirements, confirm the host's actual loaded version and
  class source before making a deployment applicability decision.
- `incomplete` means invalid evidence, stale feeds, scanner failure, missing
  recognition or an unidentified runtime input. This is the only finding
  status with a nonzero exit. These checks are independent of product CI.

## Operating proposal

Run the command daily against the unchanged active subjects, refresh the
feed, and notify a designated private Hive/security triage owner of new or
materially changed matches and incomplete assessments. Keep all severities.
Retain each active subject and binding for its supported life in existing
private storage. For an initial trial, keep ordinary raw runs and superseded
subjects for 30 days and retain change/triage evidence for 90 days. Preserve
open triage evidence and positive controls while they remain relevant.
A private GitHub Actions artifact or an existing private file store can retain
these directories. Retrieval should reconstruct the three-file subject and
pass binding and recognition checks before the retained copy is relied on.

Cadence, owner, notification destination, retention and any hosted path need
maintainer confirmation. A successful manual scan supplies assessment evidence.
Operational alerting also needs proof of detection and delivery to the named
owner.
