# Postprocessing before artifact formation

The deployment pipeline is completed Models → rendering → postprocessing →
artifact formation/bundling → required ArtifactChecks → publication.
`ApplicationPackageRenderer.render` returns `RenderOutput`: the immutable
ContributionLedger, deferred ArtifactFinalizer assignments and required checks.
`RenderRuntime` invokes the JDK-only Java `RenderPipeline.finish` and returns the
finished checked ArtifactSnapshot. Packages no longer return a previously checked
snapshot. The CLI publisher and stdout adapter receive only the successful result.

## Generic host and Operations contract

`ContributionProcessor` accepts finished ContributionContent and its actual Origin
and returns finished content. It receives no Model, Builder, Kubernetes type,
Environment or template frontend. Each step has an explicit stable diagnostic ID.
The host supplies two lists: Operations steps first, then mandatory Schelm steps,
in list order; each step visits contributions in ledger order. Duplicate IDs fail
before processing. The MVP exposes this Java seam; no Operations rule engine,
registry, descriptor grammar or dynamically loaded processor is supplied.

Steps cannot add/remove/reorder contributions or change Package assignments. They
may rewrite text/media type. Finalization and every Package-required check run
only after all steps succeed. No earlier report/token can approve changed output.
Validators remain independently callable and read-only. Processors are trusted
code; arbitrary external side effects cannot be rolled back.

Each changed contribution records a Transformation(processorId, actual Origin).
The ledger and final snapshot carry that ordered history, without fabricating
source locations. Unchanged content adds no transformation. Origins remain the
actual selected Script/root/backend frame. Compiled Worker/Keycloak streams name
the actual renderer JAR and implementation, with their single call/contribution
positions, rather than pretending to have Script or Model-field origins.
No old output spans cross the stage: standalone artifacts conservatively retain
all contribution origins; bundlers create fresh spans against transformed text.
This is in-memory provenance, not an output-directory ownership inventory.

A processor failure raises ProcessingFailure with step ID, Origin and cause and
returns no snapshot. The publisher is never reached, so the existing destination
remains unchanged. The CLI maps processing failures to render status 9 under the
authoritative [exit-status catalog](../../docs/reference/exit-status.md); the runtime
keeps typed facts independent of process status. See the [publication contract](PUBLICATION.md).

## Kubernetes deployment identity and reserved annotations

Operations must set the root `deploymentId` in `schelm.yaml`, e.g.:

```yaml
deploymentId: acme/orders-eu-prod
```

The ID is a stable, explicit deployment-instance identifier, not a Package name,
version, Environment name, namespace, timestamp, generated UUID or checkout path.
Choose a unique ID for each independently owned deployment; retain it when
upgrading a Package or moving its checkout. Fixtures reuse an example ID across
Environment selections for demonstration, not a recommendation to co-deploy them.
There is no registry enforcing uniqueness across checkouts or clusters. Changing
this field explicitly changes the declared owner; live adoption is outside scope.
The adapter requires 1–253 ASCII characters, beginning alphanumeric and followed
by letters/digits or `. _ : / -`. These are annotation values, not label values.

The CLI always supplies KubernetesOwnership as the final Schelm step with an
explicit Context(deploymentId, applicationPackage.id, applicationPackage.version,
selectedEnvironmentName). Package authors do not author these in every Script.

| Annotation | Meaning |
| --- | --- |
| `schelm.io/deployment-id` | Stable owner; only `deploymentId` supplies it. |
| `schelm.io/managed-by` | Literal `schelm`. |
| `schelm.io/package` | Informative selected Application Package ID. |
| `schelm.io/package-version` | Informative selected Package version. |
| `schelm.io/environment` | Informative selected Environment name. |

The entire annotation prefix `schelm.io/` is reserved. An already present
known key must equal the expected value; differing values (including conflicting
owners or stale informative values) and unknown keys under the prefix fail.
Fresh rendering after a Package upgrade retains the same deployment ID and emits
the new informative version. Reprocessing an old annotated stream with a different
context fails instead of silently replacing its declarations. Operations steps
run before this enforcement and must not set conflicting reserved annotations.
Unrelated annotations and every label retain their values. No ownership label,
ownerReference, cluster lookup, resource adoption, pruning or uninstall is added.
These declarations alone are not proof of ownership in a live cluster.

## Selection, YAML and presentation

The deployment host explicitly selects the Kubernetes adapter. Within that host,
all bare `application/yaml` contributions are Kubernetes streams, regardless of
whether produced by maintained targets, literal text, a future template frontend
or compiled Worker/Keycloak renderers. Every document must be a string-keyed
resource mapping with string apiVersion/kind. Empty streams/documents, malformed
or duplicate-key YAML, aliases, unsupported tags/directives and exact core
`apiVersion: v1` / `kind: List` envelopes fail. An unrelated API-group resource
whose kind is `List` follows the normal resource path; no kind suffix is inferred.
No nested List expansion or new template engine is supplied. Non-Kubernetes YAML
belongs in a separate host policy; it is rejected by this Kubernetes deployment
policy rather than guessed to be a resource. Other media types, including
text/plain and application/json, pass through byte-for-byte as Strings; this
adapter does not claim to manage JSON-encoded resources. Required Package checks
can still reject unsupported media independently.

The adapter uses the existing bounded SafeConstructor YAML parser (including
lexical timestamp strings) and deterministic block emission with explicit document
starts and ends (`---` / `...`). Explicit endings protect terminal block LF from
readers that trim surrounding document whitespace. Its shared SnakeYAML Representer quotes String values, with a literal-block
exception for suitable LF-only multiline text. It lets the emitter choose exact
chomping/indentation and fall back to quotes for unsuitable whitespace. CR/CRLF,
NEL, Unicode line/paragraph separators, tabs and controls do not request blocks.
The same output policy is used by maintained-target and generic class-renderer
serialization; no hint metadata needs to survive this re-emission. See the
[qualified multiline policy](https://github.com/schelm-io/schelm-manifests/blob/main/README.md#readable-multiline-string-output).
The `representMapping` hook changes only safe String key nodes to plain style;
keys never request block style. Plain candidates match
`[A-Za-z_][A-Za-z0-9_./-]*`, must resolve as String in SnakeYAML's existing Resolver,
and exclude Kubernetes' additional Boolean spellings `y`/`n` (case-insensitive).
This covers conventional field names and qualified annotation/label keys; other
keys conservatively remain quoted, including numeric-leading keys, boolean/null
words, dates, scientific notation and Unicode keys. SnakeYAML's own emitter still
handles syntax and escaping. This is a fixed narrow allowlist, not another scalar
resolver or configurable formatting policy.

Neither value nor key safety relies solely on SnakeYAML's resolver: for example, plain `0o10` remains
a string to SnakeYAML but becomes integer 8 in Kubernetes' YAML-to-JSON decoder.
Numbers, booleans and null values keep their ordinary typed representation. The
same emitter handles maintained targets, literal YAML and compiled Package output;
there is no frontend-specific path or decoder subprocess during rendering.

Before returning content it reparses the complete emitted stream with that
same parser and requires equal document counts and equal transformed document
values (`Objects.equals` over the parsed trees). This includes nested collections,
string/number/boolean/null distinctions and lexical date/timestamp strings. A
parse failure or value mismatch fails the processor before artifact formation;
the normal ProcessingFailure retains its step ID and actual contribution Origin.

The existing scalar corpus round-trips through ownership unchanged. Focused
controls also preserve nested maps/sequences, safe set/ordered-map/merge values,
literal/folded strings, CR/LF/tab, NEL, Unicode line/paragraph separators and emoji.
The guarantee is equality in the existing bounded parser's value model, not full
YAML dialect emulation or additional Kubernetes schema acceptance. The
restrictions on exotic numeric forms, non-string mapping keys and tag coercions
remain; this guard does not widen that Kubernetes compatibility claim.

The default emitter previously normalized escaped NEL `"a\u0085b"` (U+0085) to
LF when using a block scalar. Explicit double quotation now preserves that string.
The same-parser guard remains: for example, `"a\0b"` (U+0000) is still represented
as unsupported `!!binary` and rejected. Other emission parse failures or value
changes also remain fatal.
Existing unsupported input constructs (including explicit timestamp/binary/pairs
tags, aliases and directives) remain unsupported. No alternate parser, dialect
switch, binary coercion or text-editing fallback is introduced.

Successful output preserves data values, unrelated labels and annotations, but
**drops comments and normalizes formatting/quoting**. Text-renderer comments are therefore
not lossless through Kubernetes postprocessing. Bundling itself still retains the
transformed member text. Reprocessing with the same context is byte-idempotent.

## Coverage

`OwnershipSpec` exercises literal multi-document YAML, foreign metadata and scalar
values, explicit comment loss, text pass-through, idempotence, reserved conflicts,
processor diagnostics, ordering, actual origins/fresh spans, and transformation-
induced duplicate/UNCHECKABLE failures after bundling, exact core List exclusion
and unrelated-group List acceptance through the independent checker.
`YamlScalarSpec` reuses the scalar corpus through ownership and covers nested safe
collections, string forms and explicit failures for unsupported binary emission.
Its focused ConfigMap string/key corpus includes `data.mode: "0o10"`, octal/binary/hex,
boolean/null/numeric/scientific and date/timestamp-like strings. Expected values
were captured with the established `sigs.k8s.io/yaml v1.4.0` oracle. The regression
passes **emitted** YAML from both literal input and a real maintained ConfigMap
target/backend to the already pinned kubeconform v0.7.0, whose bundled
YAML-to-JSON decoder is that same version, using local string-type/exact-enum
constraints for every data entry, including the exact key set. The fixture keeps
`"0o10"` and `"8"`, `"true"`/`"yes"`/`"y"`, null-like words, scientific and date-like
String keys distinct. Negative controls show that an unquoted `0o10` value changes
type and an unquoted `0o10` key can collide with `"8"`, despite SnakeYAML seeing the
original String key. Separate decoder controls preserve actual numeric, Boolean
and null values from the scalar corpus. Readability, deterministic fresh emission and
byte-idempotence are asserted for both literal and maintained-target input. This introduces
no Go toolchain dependency to normal checks and no renderer subprocess.

The executable CLI also exercises an unsupported-emission processing failure.
Executable CLI tests run
Order and Worker test/prod through the automatic adapter, compare complete fixed
Order fixtures and verify previous-directory preservation on processor failure.
The separate Keycloak qualification checks metadata and all native manifest values
at both upstream pins. The standalone API/runtime Java consumers compile the new
contract; the publisher consumer uses only API/runtime/JDK with a generic processor.
No IDE, cluster or general offline policy-engine acceptance follows from these tests.
