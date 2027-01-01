# Optional author test mechanics

Set `schelmEngineVersion` to the version of the finished Engine publication
and use `testImplementation "io.schelm:schelm-test-support:${schelmEngineVersion}"`.
This standalone Java 21/Groovy 5.1.3 build publishes a framework-light library;
Spock is only its own test dependency. It consumes public KlumAST 4.3.0-rc.2 via the
ordinary Schelm dependencies. Its Wrapper runs `check publishToMavenLocal`; use
an assignment-owned Maven repository and publish API/runtime/target-yaml first.
The authoritative qualification runner publishes this artifact before the
separately built standard Supplier tests consume its coordinates.

- `ScriptRenderTest(loader, ownersByClass)` owns an immutable fixture catalog.
  Map each selected target Class to the path of its exact defining JAR. The
  catalog can use multiple JARs. It checks each target's artifact and loader
  identity, then invokes its public unkeyed factory and the production backend.
- `prepare(inputRoot, entries, helpers)` captures original selected source through
  `RenderPlanner`/`GroovyScriptRenderer`. The returned immutable `PreparedRender`
  handle privately pairs the production `PreparedPlan` with the same catalog's
  required-check scopes. It belongs to the caller; there is no hidden/global cache
  or API accepting an arbitrary prepared plan on another catalog.
- `prepared.render(bindings, bundlePath, defaultNamespace, operations, schelm)` runs
  the production executor and `RenderPipeline.finish`, including the mandatory
  `KubernetesDuplicateCheck`. Supply postprocessing choices explicitly. Fresh
  Script instances/Bindings execute each entry on every invocation. Caller-passed
  mutable binding values retain their ordinary identity and are not deep-copied.
- `YamlDocuments.artifact(snapshot, path)`, `documents(artifact)` and
  `resource(documents, apiVersion, kind, name, namespace)` provide bounded
  structural access without discarding the real snapshot or raw YAML. Missing
  and ambiguous selections fail. The actual `documents(artifact)` parsing boundary
  also requires `application/yaml`; YAML is parsed as a stream, never regex-split.
- `ModelFixtures.yamlResource(schema, callerLoader, resource, key, context, overrides)`
  closes its strict UTF-8 resource reader (malformed encoding rejects) and delegates to production
  `ModelFileLoader.loadYaml`. Use production `load` for Files and `fromMap` for
  Maps. Keys, source names, selected Environment context and semantic assertions
  remain the author's. No fixture Application or Environment selector is supplied.

Keep this dependency test-only. It must not become a bundled Package dependency.
The [neutral author examples](../../libraries/reference-supplier/src/test/groovy/io/schelm/supplier)
show author-owned selections/Models, defaults/null/absence semantics, immutable
inputs, typed projections, actual duplicate-resource failure and independent
entry/repeated execution controls. See the [author guide](../../docs/adopter-journey/author-testing.md)
for setup and phase boundaries.

These tests cover in-process Supplier rendering and Model construction. Completed
Package ownership/admission, archives, locks, resolver/CLI isolation, OS publication
and cluster policy remain independent checks. For an actual Application Package,
reuse its real descriptor/selected declarations and `ScriptPackageRenderer`; do
not synthesize a complete descriptor just to execute Supplier text.
