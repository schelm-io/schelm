# Deliver one Application to independent operators

The Orders and Billing teams use the same Records integration. The Supplier
publishes a shared `AuditFacts` contract JAR and a separate library with its
rendering and preparation code. Each Application packages the Supplier release
it uses. Each operator owns its compiled Environment, stage data and deployment
decisions. Both Applications can use the exact same shared contract without
sharing a release schedule.

The versions below illustrate adoption over time. The
[archived CLI qualification](../../qualification/qualify-independent-operations.py)
builds the corresponding Orders and Billing controls and tests real, finished
ZIPs with the extracted launcher. The
[delivery contract](../contracts/independent-operations.md) specifies producer
declarations, checkout files and CLI behavior. For copyable end-to-end commands
with the reference Packages, start with [First Render](first-render.md).
The [Records and PostgreSQL walkthrough](database-publications.md#bind-the-records-supplier-twice)
shows both Records mounts with the stock Operator and authored YAML.

## 1. Publish a new Supplier release

The Supplier publishes implementation 2 alongside implementation 1. It can
improve rendering or add an audit check using the existing `AuditFacts` API
while retaining the original contract 1.0 JAR. Both Applications and all
operators can keep their existing builds, Models and locks. Publication alone
changes no deployment.

If the publisher changes the shared JAR, a claim of binary or semantic
compatibility tells teams what they might adopt. ScHelm's initial admission
still requires the exact original main JAR the Application compiled against,
identified by the contract ID, Class anchors, coordinates and digest. A newer
contract needs a deliberately selected and qualified pairing. Rebuilding the
JAR at the same coordinates still fails if its bytes change.

## 2. Upgrade Orders while Billing stays on its release

Orders selects Supplier 2 and builds Orders 2 once, still against contract 1.0.
It tests its completed Model, preparer and renderer with representative
Environment and Fact fixtures. The finished ZIP contains Supplier 2 and the
selected original Scripts. Its descriptor records the shared compile artifact.
Orders needs no concrete Operator Schema or production data to publish.

Billing keeps Billing 1 with Supplier 1 and contract 1.0. Operators update a
local Application selection and renew its lock when they choose to adopt
Orders 2. The Orders release needs no simultaneous Billing build, operator
release or change to any existing deployment.

## 3. Use the same Orders ZIP with different operators

One operator selects Orders 2 with its infrastructure-oriented Standard
Operator. Another selects the byte-identical Orders 2 ZIP with its independently
compiled Team Operator. Each Operator ZIP carries the original contract 1.0
JAR and defines its own concrete roots. Each deployment reviews its selected
profile, stage and Fact assignments, then resolves its selected Packages. Production pins the Application per deployment
and the Operator per context. `render` completes both Models, selects the original
Facts and runs joint checks before generating output.

Different endpoints or naming policy can produce different output. Equivalent
effective inputs in the archive control yield the same Test output across
Operators with different compiled roots and JARs. The Orders team publishes
once, and each operator adopts without coordinating a change among the others.

## 4. Reorganize one operator's Environment

The Standard operator releases a new Operator ZIP with a new Environment root
and moves inline inventory into shared and stage-specific typed files. It keeps
contract 1.0, preserves the publication keys, and updates its Operations
project and stage routes. It can stage Orders against a new profile and a
separate project file when Billing still needs the old layout. After resolving
and reviewing the new Orders lock, it checks the selected stage and renders
the same Orders ZIP. The typed-file control verifies matching Test output with
equivalent inputs, a Prod override and Test replay.

The Application producers and other operators publish nothing. Billing can
keep its prior Operator selection, Operations plan, assignments and lock
until it chooses to migrate.

## 5. Meet a new Application requirement locally

On adopting Orders 2, the operator assigns its existing `audit` Fact to
`records.audit` in the Orders stage assignments. If the needed service is
missing, the operator provisions it outside ScHelm and adds a typed Fact to
its own inventory. The assignment selects the original object. Several
consumers can share a registered Fact. The inventory rejects duplicate handles,
repeat occurrences of the same original, and publications with the same scope,
exact Class and publication key. Multiple aliases can advertise one original.
See the [binding vocabulary](../../CONTEXT.md#binding-vocabulary).

A pair can pass artifact admission and intrinsic Operations validation yet
fail when Orders prepares it. For example, an endpoint suitable for the primary
database can fail the archive policy. Joint preparation checks that policy
even when the render Script reads only the primary connection. Missing or
wrong-type assignments and ambiguous bindings also fail before rendering. The
archive control checks for local diagnostics and preservation of prior output.
The assignment and stage data are versioned checkout inputs. They require no
new lock when the selected profile and Package artifacts stay the same.
Billing and operators that have yet to adopt can continue independently.

## 6. Adopt at different times and replay a pinned deployment

One Operations project can serve Orders 2 with Supplier 2 and Billing 1 with
Supplier 1. Their Applications carry their own Supplier code, and their
deployments have separate assignments and locks. If a later Orders release
needs incompatible contract 2.0, the operator can move it to a profile that
carries that exact artifact. Billing can stay on its current profile and lock,
with a separate Operations project if the two releases need different layouts.
Orders 2 and the incompatible Operator fail admission before a new lock is
written. Other operators can leave their selections in place.

For replay, restore the matching checkout revision, Operations project, profile,
stage, Models, assignments, reviewed lock and CLI. Use the exact ZIPs in the
verified cache. The archive control replays from that cache with the source
ZIPs removed and rejects missing or changed cached bytes. A reviewed lock pins
the Packages. Replaying a render also requires the corresponding authored inputs
and execution context. Operators handle live cluster and external service
rollback separately.

## Check the selected stage during authoring

The [Operations workbench](../../modules/cli/README.md#operations-workbench)
uses a matching reviewed deployment lock and local Operator cache. It can
validate the selected Operations Model without reading Application bytes. Use
`ops schemas` to verify selected schema resources, ownership, file paths and
the applicable overlay Builder metadata. Use `ops validate` for compiled
roles, factories, Model completion and inventory checks. Use `render` for
the selected pair's Fact assignments and joint checks. `ops ide` prints
associations for review. Editor behavior depends on applying and verifying those
associations in the editor.
