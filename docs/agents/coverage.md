# Engine coverage and SonarQube Cloud

The engine CI workflow enables JaCoCo for the existing Gradle `Test` tasks in
the root engine build, including the CLI's `publishedPackageTest`. After
qualification succeeds, `engineCoverage` reads those execution files and
compiled classes. It writes 14 XML reports, one per module, including
`klum-cli.xml` and the ScHelm CLI and CLI Schema reports. Shared root
execution data credits cross-module calls to the module that owns the code.
The report task schedules no tests or compilation. The workflow retains
the reports with the qualified engine and manifests revisions in the
`engine-coverage` artifact. The Actions log reports XML bytes and elapsed
report and scanner time.

## Coverage scope

| Production source | Included execution and limits |
| --- | --- |
| API, Runtime, and the handwritten Runtime descriptor Schemas | Root test-worker execution, including Java and Groovy classes loaded by those tests. The published Java consumer, the bounded-heap child JVM and the Maven consumer run separately. |
| KlumCLI | Root test-worker execution and the coverage-enabled replay of the finished standalone logging probe. The ordinary callable probe runs outside this measurement. |
| ScHelm CLI, CLI Schema, Kubernetes Renderer, Target Support and Target YAML | Root test-worker execution, including calls across module boundaries. Separate CLI processes, the extracted distribution and standalone target consumers run without this agent. |
| Projection Compiler and Runtime | Both modules' compiled production classes are in the report. Coverage comes from any execution in root test workers. Standalone compiler and projection consumers use separately published artifacts and run outside those workers. |
| Gradle plugins, Package SBOM, Test Support, and Reference Platform Schema | Existing root workers plus the published Supplier and Application Gradle builds described below. |

The Supplier publication, Application custom-Supplier consumption, and
RenderScript IDE preparation gates run in single-use Gradle JVMs with JaCoCo
limited to the Engine plugin package. They resolve real published plugin markers.
IDE preparation appends coverage from its existing positive, negative, and
configuration-cache cases. The report combines the three producer execution
files with root worker data and matches them to the published plugin JAR.
Other standalone Gradle probes and their child JVMs contribute functional
qualification evidence.

The KlumCLI consumer first checks ordinary callable and standalone behavior.
During coverage qualification it replays the same standalone probe with the
pinned agent limited to the KlumCLI logging package. The report combines this
execution data with root worker data using the finished KlumCLI JAR. A
standalone-only verification requires JaCoCo to match executed
`ProcessLogging` bytecode to that JAR before combining the data.

Without coverage enabled, neither standalone path installs that agent. If the
agent cannot be prepared or started in preflight, the functional gates still
run. Missing standalone coverage or a failed instrumented replay produces a
warning after an ordinary probe pass. A successful producer with no execution
data also emits a warning. A nonzero ordinary probe or producer exit fails
functional qualification. The advisory report step requires the standalone
execution file, all three producer execution files and all expected module XML
reports before CI uploads coverage or runs Sonar analysis.

The scanner analyzes the root build's production Java and Groovy source sets
and indexes ordinary tests as tests. Compiled AST-generated types and methods
can contribute to JaCoCo counters through their owning source files. Generated
files under build directories, separate fixture source sets, vendored upstream
definitions and standalone examples and consumers are outside the source
scope. The adapted KlumWrap compiler implementation stays in scope because it
ships and contains ScHelm-specific logic.

[SonarQube Cloud's Groovy analyzer](https://docs.sonarsource.com/sonarqube-cloud/analyzing-source-code/languages/groovy)
documents support through Groovy 6. The JaCoCo XML contains Java and Groovy
line and branch counters. Check that the hosted scanner imports the XML and
reports nonzero coverage on a known exercised file of each language before
relying on a combined dashboard figure. The XML artifact remains the reference
for coverage collected by JaCoCo. Static findings, line and branch coverage,
and passing qualification each measure different properties.

Manifests owns its coverage in its own SonarQube Cloud project. The
companion implementation exercises the maintained Groovy library through
its tests and the finished-JAR consumer, and instruments its handwritten
Java metadata process during qualification.
[Manifests coverage rollout](https://github.com/schelm-io/schelm-manifests/pull/8)

## SonarQube Cloud setup

Bind `schelm-io/schelm` to one project using the SonarQube Cloud GitHub App
and select CI-based analysis. A SonarQube Cloud organization administrator
enables secretless analysis for GitHub Actions under **Administration >
Organization settings > Analysis**. SonarQube Cloud trusts workflows in the
bound repository, so grant repository write access only to trusted
collaborators.
[SonarQube Cloud secretless setup](https://docs.sonarsource.com/sonarqube-cloud/analyzing-source-code/ci-based-analysis/github-actions-for-sonarcloud/secretless-github#gradle)

The CI entry point gives `id-token: write` to the qualification job for
main and verified same-repository PRs. A read-only job verifies the GitHub PR
and native stack metadata before routing. Fork and Dependabot runs, standalone
PRs with other targets, and PRs with missing or stale context use the same
reusable qualification with `contents: read` and without OIDC permission.
After qualification and a fresh revision check, the authentication action
exchanges GitHub's OIDC token for a short-lived SonarQube Cloud token. Only
the scanner step receives that SonarQube Cloud token. The GitHub App handles
PR decoration.

The initial gate is advisory with no ScHelm coverage threshold. Dashboard
results do not affect the qualification job or merge policy. The project
owner sets the default-branch new-code period to the date of the first
verified baseline. PR new-code scope follows the PR target.

## Verify the analyzed revision

- On `main`, compare the qualification revision, scanner revision and
  completed Sonar analysis revision.
- For an eligible PR, qualification builds the synthetic merge associated
  with the GitHub Actions event. The scanner uses the raw PR head after
  checking that its tree is identical to the qualified tree. The fetched
  target, event, live GitHub PR and qualified merge parents must agree.
- Upper PRs must belong to a live native stack rooted at `main`. CI checks
  the ordered predecessors and verifies their revisions are present in the
  qualified tree. Sonar receives the PR number, source branch and immediate
  review target. The stack root determines eligibility. Sonar's new-code
  result depends on the comparison Sonar can perform with that target.
- Retargeting creates a different comparison even when the head or tree
  stays the same. Treat previous decoration as evidence of its original
  target and analysis task.

The coverage artifact records the qualified SHA and the companion SHA. PR
analysis adds the run and attempt, evaluated stack prefix, direct target,
qualified tree and scanner checkout. After submission, use
`sonar-report-task.txt` to check successful server processing and verify the
coverage import log. Confirm the comparison base in
SonarQube Cloud and look for the fresh SonarQube Cloud App check for the same
PR, head and dashboard. Use the artifact's task ID for server processing and
the check's PR and timestamps for decoration. Concurrent submissions for
the same PR and head can leave the decoration's originating run ambiguous. An absent, failed or mismatched submission is
unavailable advisory evidence. The
[Build and test workflow](../../.github/workflows/ci.yml) continues to run
the published-artifact, Package and CLI checks independently of that result.
