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
shows both Records mounts with the reference Operations Package and authored YAML.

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
Orders needs no concrete Environment Schema or production data to publish.

Billing keeps Billing 1 with Supplier 1 and contract 1.0. Operators update
the local Application selection when they choose to adopt Orders 2. In a
required stage, or where a reviewed Application pin already exists, they
update that pin deliberately. The Orders release needs no simultaneous
Billing build, operator release or change to any existing deployment.

## 3. Use the same Orders ZIP with different operators

One operator selects Orders 2 with its infrastructure-oriented Standard
Operations Package. Another selects the byte-identical Orders 2 ZIP with its independently
compiled Team Operations Package. Each Operations ZIP carries the original contract 1.0
JAR and defines its own concrete roots. Each deployment reviews its selected
profile, stage and Fact assignments, then resolves its selected Packages. Production pins the Application per deployment
and the Operations Package per context. `render` completes both Models, selects the original
Facts and runs joint checks before generating output.

Different endpoints or naming policy can produce different output. Equivalent
effective inputs in the archive control yield the same Test output across
Operations Packages with different compiled roots and JARs. The Orders team publishes
once, and each operator adopts without coordinating a change among the others.

## 4. Upgrade a shared Operations Package

The Standard operator supports 50 deployments in context `platform`. It
publishes an Operations Package patch from `1.8.0` to `1.8.1`, carrying the original
contract 1.0 JAR. In a pinned Test stage, edit the selected Operations Package version
and review one changed pin at `locks/test/operations/platform.lock`. The 50
Application selections and their pins stay byte-for-byte identical. The
standalone resolve admits the finished Operations artifact. Standalone
`ops validate` completes the Environment and checks the effective inventory.

```sh
schelm resolve --operations platform -s test --write-lock
schelm ops validate --operations platform -s test
schelm resolve --deployment orders -s test
schelm ops inspect --deployment orders -s test
schelm render --deployment orders -s test
schelm resolve --deployment billing -s test
schelm ops inspect --deployment billing -s test
schelm render --deployment billing -s test
```

For every affected deployment in that stage, resolve its exact Application
and Operations Package pair, including any shared contract JARs. Review its declared
bindings, assignments and unresolved evidence with `ops inspect`. Each
invocation covers one deployment and stage. Then exercise actual joint
preparation, checks and output with `render`. The
[shared Operations Package upgrade example](../contracts/independent-operations.md#upgrade-a-shared-operations-package)
demonstrates admission with two deployments and an incompatible Store pair.
In the [archived Orders and Billing replay](../../qualification/qualify-independent-operations.py),
the `a2` case in `exercise` inspects both deployments with the same reviewed
Operations pin. Orders reports `satisfied`. Billing reports `partial` because
its `database` assignment is outside the selected declarations.

To stage a move to a new Environment root or typed Operations layout,
register a separate context selecting the new profile. Use a separate project
file if the layout needs it. Pin the new context per required stage, move and
check Orders there first, and keep Billing in the original context until it
is ready. The archived typed-file control verifies equivalent Test output,
a Prod override and Test replay. The Application teams can keep using the
same finished ZIPs through that Operations change.

An ordinary Orders Application patch follows the reverse ownership path.
Update Orders' descriptor and any necessary Model fields. If the stage
requires an Application pin or one already exists, update and review just
that pin before ordinary resolve and render. Billing and the shared Operations
pin stay on their selected artifacts. The
[stage-branch walkthrough](../contracts/independent-operations.md#promoting-one-application-patch-through-stage-branches)
shows that patch through Prod.

## 5. Meet a new Application requirement locally

On adopting Orders 2, the operator assigns its existing `audit` Fact to
`records.audit` in the Orders stage assignments. If the needed service is
missing, the operator provisions it outside ScHelm and adds a typed Fact to
its own inventory. The assignment selects the original object. Several
consumers can share a registered Fact. The inventory rejects duplicate handles,
repeat occurrences of the same original, and publications with the same scope,
exact Class and publication key. Multiple aliases can advertise one original.
See the [binding vocabulary](../../CONTEXT.md#binding-vocabulary).

Resolve the Orders deployment and stage, then run `ops inspect` for that same
selection. Review the `records.audit` binding and its assignment to the
original Fact. A missing declared binding can appear here even after strict
Operations validation succeeds. Run `render` for the same pair to exercise
joint preparation. An endpoint suitable for the primary database can fail
the archive policy even when declared inspection is satisfied. The
[Stock Records archive checks](../../qualification/qualify-independent-operations.py)
`exercise_stock_records` and `exercise_stock_inspection` cover strict
validation with the missing publication, the reported missing binding, and
the separate joint policy rejection with prior output preserved.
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
Orders 2 and the incompatible Operations Package fail admission before a new lock is
written. Other operators can leave their selections in place.

For replay, restore the matching checkout revision, Operations project, profile,
stage, Models, assignments, applicable role pins and CLI. Use the exact ZIPs in the
verified cache. The archive control replays from that cache with the source
ZIPs removed and rejects missing or changed cached bytes. A reviewed lock pins
the Packages. Replaying a render also requires the corresponding authored inputs
and execution context. Operators handle live cluster and external service
rollback separately.

## Check the selected stage during authoring

The [Operations workbench](../../modules/cli/README.md#operations-workbench)
uses the local Operations ZIP and the applicable context pin or optional-stage
selection evidence. It validates with a deployment or standalone context
selected. Use
`ops schemas` to verify selected schema resources, ownership, file paths and
the applicable overlay Builder metadata. Use `ops validate` for compiled
roles, factories, Model completion and inventory checks. Use `ops inspect`
for the pair's declared binding and assignment evidence, then `render` for
actual joint checks. `ops ide` prints
associations for review. Editor behavior depends on applying and verifying those
associations in the editor.
