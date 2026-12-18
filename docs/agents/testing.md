# Documentary tests

New user-visible authoring features, and material changes to their documented
behavior, need a readable executable example. Keep the example beside focused
behavioral tests when that preserves a clear author journey. Use a dedicated
`<Theme>DocumentaryTest` only when several scenarios form a coherent reading
path; do not rename existing test classes merely to adopt this policy.

## Documentation and test are both maintained

Deliberately show the example twice: in user documentation or the style guide,
and in an explicitly marked, executable test. Link both ways. Documentation
should explain the authoring task and show the result, rather than only linking
to test code. It may omit imports, boilerplate and test setup for readability.
The shown API calls, semantics and claimed result must agree with the complete
test, which asserts that result. A test that merely compiles the example is not
sufficient for a documented output claim.

For Spock examples:

- Mark the documentary feature with `@Tag("documentary")`. A class-level tag is
  sufficient only when the whole class is documentary, including a dedicated
  `DocumentaryTest` class.
- Put `@See` on the same feature or class, pointing to an absolute URL for the
  relevant user-documentation source and a stable heading anchor. Use a
  repository `blob/main/...` URL until a stable rendered documentation URL is
  available. Class-level `@See` is sufficient only when that page covers all
  examples in the class.
- Identify the driving issue with `@Issue` using its full repository-qualified
  GitHub URL. A class-level annotation suffices for one shared issue; use
  feature-level annotations for different driving issues.
- From the documentation, link to the test file and identify the relevant
  scenario. Use a stable class/method identity in the prose rather than relying
  on a line number alone.

These are standard Spock annotations (`spock.lang.Tag`, `spock.lang.See` and
`spock.lang.Issue`), applied in the existing test source set and ordinary test
execution. A tag does not create a separate CI lane or prove documentation
consistency. Java, shell and other checks can remain the independent evidence
for their boundary; do not invent annotations or a traceability framework to
make every check documentary.

## Standards review checks for drift

For a relevant change, the Standards reviewer (the worker's Standards subagent
where the workflow uses one) checks both directions: the documented example
points to its marked test, and the test points back to the right documentation.
Check the explicit documentary marker, API calls, semantics, expected results
and any omitted setup. Correct drift in either copy. A green test alone does
not establish that the documentation still matches it.

## Scope and evidence

Apply this prospectively to new and materially changed examples; no bulk
annotation, historical test rewrite or separate duplicate qualification suite
is required. Reuse an existing representative scenario where it demonstrates
the author journey. Preserve focused negative tests and independent
finished-artifact, original-schema and compatibility checks where the changed
boundary needs them. Compilation, generated editor metadata, native IDE
completion and runtime output are separate evidence.

No code extraction, documentation-generation framework, completeness gate or
extra test matrix is introduced by this policy. The broader proposal to require
issue annotations on all new tests remains separate in
[Engine #42](https://github.com/schelm-io/schelm/issues/42).
