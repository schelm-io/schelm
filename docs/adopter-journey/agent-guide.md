# Agent-assisted first steps

Give the agent this guide and explicit local paths to the finished
Chart, its Values/context, the ScHelm checkout and an experiment directory. The
ScHelm repository is sufficient for public examples; it does not give an agent
access or publication authority for the private application repository.

## Working guidelines

- Start with the [journey](README.md), selected revision's repository
  instructions and [authoring references](package-authoring.md). Check actual
  source/help when a plan and implementation disagree.
- Keep the original built Chart and Values unchanged. Put the first Supplier,
  Application, concrete Models, baseline output and generated output in clearly
  separated locations. The original workload build is outside this experiment.
- Choose one coherent slice whose entire output can be compared. Inventory
  unsupported resources/features explicitly; do not call a partial comparison
  full equivalence.
- Preserve the common-Chart/Application/Operations ownership split. Reuse the
  existing construction, rendering and finished-product contracts; avoid a
  framework or producer-plugin project merely to prepare the experiment.
- Capture the first failing command and diagnostic before making a bounded fix.
  Distinguish source inspection, successful build, local rendering, manifest
  comparison and live behavior; one does not establish the others.
- Use offline rendering inputs and local artifact locations. Building and
  publishing into the experiment's isolated local Maven repository is part of
  the journey. Cluster access, apply, remote publication and changes to production
  pipelines are outside it. Workload Secret references need no runtime secret lookup.
- Keep private Values, names, endpoints, manifests and raw logs in the local
  experiment. Public feedback uses newly authored neutral reproductions or an
  anonymized summary approved for sharing. Do not copy private implementations
  into ScHelm to demonstrate a gap.

## Starting prompt

Replace the bracketed paths/scope before handing this to the agent. It is an
assignment template, not a runnable command or authorization to access other
repositories.

```text
Implement the first bounded ScHelm adopter slice in [experiment directory].
Inputs: finished Helm Chart [path], ordered Values [paths], rendering context
[release/namespace/Helm and Kubernetes versions/API capabilities], and ScHelm
checkout [path and chosen revision]. Scope: [one coherent resource/feature set].

Read AGENTS.md, CONTEXT.md and doc/adopter-journey/README.md in the ScHelm checkout.
Use its build-cli.md and package-authoring.md and inspect the linked examples.
Build the CLI locally if necessary, preserving the isolated Maven repository
for dependent builds. Do not change the original Chart or its workload build.

Render the original Chart twice with identical inputs; record any intrinsic
output variability separately before selecting a comparison baseline.
Create a reusable Supplier library
for the selected common-Chart behavior and a consuming Application Package,
with a compatible Operations Package and explicit concrete Models. Use the
ordinary verified resolve/render path from a separate GitOps checkout. Use a
pragmatic producer build; no Maven integration or Gradle plugin is required.

Compare complete resource sets and semantic fields for the selected scope.
Explain intentional differences and retain unsupported behavior as findings.
Do not deploy, access a cluster, publish artifacts remotely or send private content.

Record the exact versions, commands, expected/observed differences and first
failure evidence using doc/adopter-journey/feedback/README.md. Separate local
private evidence from any proposed public summary. Report which steps actually
ran and which practical gaps need a ScHelm or KlumAST decision.
Also record concrete benefits of Supplier reuse, typed configuration, earlier
validation and simpler authoring, including any tradeoffs.
```


Native Models are sufficient for the first slice. Do not silently claim support
for unchanged Helm Values or `tpl` evaluation before that path is implemented
and qualified.
