# First ScHelm adopter journey

If you are new to ScHelm, [render the Worker example from source](first-render.md)
before trying an integration of your own. Then [follow Worker from Schema to deployment](worker-journey.md)
to see how application and environment inputs become runtime configuration
and deployment resources.

See [independent delivery](independent-delivery.md) for a worked example of
multiple operators adopting the same finished Application at different times.
Use the [GitOps repository guide](gitops-repositories.md) to choose a checkout
layout and author the repository policy, stage inputs and pins.

Use a concrete, already built Helm Chart to try ScHelm with real configuration.
Extract the reusable common-Chart behavior into a Supplier library and embed it
in one Application Package. Compare the resulting manifests locally and feed
practical gaps back into the project.

This is a starting guide for an experiment, not a claim that a real Chart has
already been migrated. The Package/CLI reference and the neutral Supplier author
tests are executable. Check the chosen revision and the linked examples before
treating a planned capability as available.

## 1. Keep a reproducible starting point

Record the ScHelm commit, Java/Helm versions, finished Chart version/content,
dependency Charts, ordered Values files and any explicit overrides. Retain the
release name, namespace, Kubernetes version/API capabilities and other flags
used to render the reference. Work on copies or a separate experiment directory.
The existing Chart and Values remain the comparison inputs.

The Chart's build system is irrelevant to this journey. Likewise, the first
Supplier/Application artifacts can use the [Gradle Package plugin and standalone example](../../integration/external-producers/README.md).
Maven integration is optional; the finished Package contract stays independent
of its producer build tool.

## 2. Build and launch the CLI

Follow [Build the CLI locally](build-cli.md). It builds the executable
locally. Keep the isolated repository path for your producer builds.
No separate binary delivery or installation service is needed.

## 3. Set up Supplier, Application and deployment inputs

Follow [Package authoring](package-authoring.md) for ownership, project shape
and links to the actual build/Schema/renderer examples. Start with one coherent
piece of the common Chart and one consuming Application. Make the supported
scope explicit; record the remaining objects and behavior rather than silently
dropping them.

The completed runtime inputs remain an Application Package, an Operations Package
and concrete checkout-authored Models. Supplier libraries are producer
dependencies embedded in the Application product. Start with Engine Fact
types where they fit. Publish a small reusable contract JAR if both the
Application and Operations Package builds need a shared Fact type.

Use [Author testing](author-testing.md) for fast Schema, projection and original-text
render checks before widening to the completed Package/CLI boundary.

## 4. Resolve and render from a separate checkout

Use the normal `schelm.yaml`, `resolve`, stage-appropriate Package proof and `render`
path from the [CLI guide](../../modules/cli/README.md).
Keep authored Models and baseline manifests outside the generated output
directory, which ScHelm replaces in full. Confirm that the packaged CLI works
from a working directory other than the producer project.

After resolving the Packages, run `schemas` to export the pinned input schemas
for editor use. The example checkouts use native ScHelm Models.

## 5. Compare the manifests

Render the finished original Chart twice locally with identical recorded
inputs/context before establishing the baseline. Record any intrinsic variability
separately, such as random values, generated certificates, timestamps or
context-dependent behavior. Do not treat that variability as a ScHelm difference
or hide it through broad normalization.

Run ScHelm on the corresponding Models. Compare the complete resource sets by
API group/kind, namespace and name, then compare their fields. Normalize YAML
presentation and document order; preserve meaningful list order and values.

Explain intentional differences, including ownership annotations, individually.
Do not blanket-remove names, labels, checksum annotations or other fields to
make the comparison pass. A missing resource, changed default or unsupported
Values branch is a finding, not a successful equivalence result. Check the
concrete Kubernetes target/renderer coverage needed by this Chart; the current
maintained library is deliberately bounded.

This comparison proves local rendering behavior. ScHelm has no cluster/apply
step; deployment and any subsequent live checks belong to the deployment
system.

## 6. Keep the findings useful

Use [Agent-assisted work](agent-guide.md) to delegate a bounded first slice.
Record observations with a neutral reproducer and the exact revisions and commands used. GitHub
Issues remain authoritative for accepted work and acceptance criteria.

Record what works well too: useful Supplier reuse, clearer typed configuration,
earlier validation and simpler authoring are outcomes of the experiment, even
when the manifests intentionally remain equivalent.

A useful first result is an independently built Supplier/Application pair,
ordinary CLI consumption with a compatible Operations Package, and an explained
manifest comparison. Packaging convenience, broader target coverage and
Environment composition should follow the demonstrated gaps.
