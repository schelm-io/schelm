# Engine coverage and SonarQube Cloud

The engine CI workflow enables JaCoCo for the existing Gradle `Test` tasks in
the root engine build, including the CLI's `publishedPackageTest`. After
qualification succeeds, `engineCoverage` reads those execution files and
compiled classes. It writes one XML report per module from the shared
execution data so that cross-module calls are credited to the module that
owns the code. It schedules no tests or compilation. The workflow retains
the reports with the qualified engine and manifests revisions in the
`engine-coverage` artifact. The Actions log reports XML bytes and elapsed
report and scanner time.

## Coverage scope

| Production source | Included execution and limits |
| --- | --- |
| API, Runtime, and the handwritten Runtime descriptor Schemas | Root test-worker execution, including Java and Groovy classes loaded by those tests. The published Java consumer, the bounded-heap child JVM and the Maven consumer run separately. |
| CLI, Kubernetes Renderer, Target Support and Target YAML | Root test-worker execution, including calls across module boundaries. Separate CLI processes, the extracted distribution and standalone target consumers run without this agent. |
| Projection Compiler and Runtime | Both modules' compiled production classes are in the report. Coverage comes from any execution in root test workers. Standalone compiler and projection consumers use separately published artifacts and run outside those workers. |
| Gradle plugins, Package SBOM, Test Support, and Reference Platform Schema | Existing root workers plus the published Supplier and Application Gradle builds described below. |

The Supplier publication and Application custom-Supplier consumption gates
also run in two single-use Gradle JVMs with JaCoCo limited to the Engine
plugin package. They resolve real published plugin markers. The report
combines their execution files with the existing root worker data and matches
them to the same published plugin JAR. Other standalone Gradle probes and
their child JVMs continue to contribute functional qualification evidence.

If the published-producer agent cannot be prepared or started in the
preflight, those gates run without it. A successful producer that writes
no execution data emits a warning. A nonzero producer exit still fails
qualification. The advisory report step requires both producer execution
files and all expected module XML files before CI uploads coverage or
runs Sonar analysis.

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
main and eligible same-repository PRs. Fork PRs and Dependabot runs use the
same reusable qualification with `contents: read` and without OIDC
permission. For public fork PRs, GitHub also withholds OIDC.
After qualification and revision checks, the authentication action discovers the
project and organization keys and exchanges GitHub's OIDC token for a
short-lived SonarQube Cloud token. Only the scanner step receives that
SonarQube Cloud token. The GitHub App handles PR decoration.

The initial gate is advisory with no ScHelm coverage threshold. Dashboard
results do not affect the qualification job or merge policy. The project
owner sets the default-branch new-code period to the date of the first
verified baseline. PR new-code scope follows the PR target.

## Verify the analyzed revision

- On `main`, compare the qualification revision, scanner revision and
  completed Sonar analysis revision.
- For a same-repository PR targeting `main`, qualification still builds GitHub's
  synthetic merge. The scanner uses the PR head only when its Git tree is
  identical to that qualified tree and the fetched target matches the PR
  event. If they differ, rebase or merge the current target into the branch
  and push so the latest PR run can analyze the qualified source.
- Fork and Dependabot PRs have coverage artifacts when qualification passes.
  The credentialed scanner is skipped.
- GitHub can run qualification for upper native stack entries targeting
  another PR branch. Those entries have no Sonar submission. After retargeting to `main`, use a fresh PR run
  from a pushed revision and check the new target and head. Earlier decoration
  applies to its original target, head and analysis task.

The artifact records the qualified SHA, the scanner checkout SHA and the PR
base when applicable. After a successful submission it includes the scanner
task metadata with the dashboard and compute-engine task links. Check task
completion, the report-import log, and file-level coverage in the dashboard.
The [Build and test workflow](../../.github/workflows/ci.yml) continues to run
the published-artifact, Package and CLI checks.
