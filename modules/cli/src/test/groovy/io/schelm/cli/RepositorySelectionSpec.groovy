// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.targets.yaml.ManifestYaml
import spock.lang.Issue
import spock.lang.See
import spock.lang.Specification
import spock.lang.Tag
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class RepositorySelectionSpec extends Specification {
    @TempDir Path temp
    Path root

    def setup() {
        root = Files.createDirectory(temp.resolve('checkout')).toRealPath()
    }

    @Tag('documentary')
    @See([
        'https://github.com/schelm-io/schelm/blob/main/modules/cli/README.md#selecting-a-checkout-target-and-stage',
        'https://github.com/schelm-io/schelm/blob/main/docs/adopter-journey/gitops-repositories.md#one-deployment-at-the-checkout-root'
    ])
    @Issue('https://github.com/schelm-io/schelm/issues/144')
    def 'a small repository selects its deployment and can explicitly select its Operations context'() {
        given:
        file('schelm-repo.yaml', [stages: [test: [production: false]]])
        deployment('orders', 'schelm.yaml')
        project('ops.schelm.yaml')

        expect:
        select().deployment().deploymentId == 'orders'
        select(target: '.').stageName() == 'test'
        select().lockMode() == LockMode.OPTIONAL
        select(operations: 'default').application() == null
        select(target: './ops.schelm.yaml').operatorLock() == root.resolve('locks/test/operations/default.lock')
    }

    def 'catalog defaults are deployment-first and the caller working directory only finds the checkout'() {
        given:
        catalog(['orders', 'billing'], ['central'], [defaultDeployment: 'orders'])

        expect:
        select(cwd: root.resolve('workloads/billing')).deployment().deploymentId == 'orders'
        select(cwd: root.resolve('workloads/billing'), target: '.').deployment().deploymentId == 'billing'
        select(cwd: temp, target: 'checkout/workloads/billing/descriptor.yaml').deployment().deploymentId == 'billing'
        select(cwd: temp, checkout: 'checkout', deployment: 'billing').deployment().deploymentId == 'billing'
        select(operations: 'central').deployment() == null

        when:
        catalog(['orders', 'billing'], ['central'])
        select()

        then:
        def failure1 = thrown(OperationFailure)
        failure1.cause.message.contains('Ambiguous deployment')
    }

    def 'an Operations-only catalog may supply a default only for compatible commands'() {
        given:
        catalog([], ['central'])

        expect:
        select().context().id() == 'central'
        select(target: 'ops/central').context().id() == 'central'

        when:
        select([:], false)

        then:
        def failure2 = thrown(OperationFailure)
        failure2.cause.message.contains('needs a registered deployment')

        when:
        select([operations: 'central'], false)

        then:
        def failure3 = thrown(OperationFailure)
        failure3.cause.message.contains('needs a registered deployment')

        when:
        catalog([], ['central', 'east'])
        select()

        then:
        def failure4 = thrown(OperationFailure)
        failure4.cause.message.contains('Ambiguous Operations context')

        expect:
        select(operations: 'east').context().id() == 'east'
    }

    def 'file paths are filtered by command capability and distinct from named profiles'() {
        given:
        deployment('orders', 'team/deployment.yaml')
        project('team/project.yaml', ['test'], ['default', 'second'])
        file('schelm-repo.yaml', [
            deployments: [orders: [descriptor: 'team/deployment.yaml', operationsContext: 'central']],
            operationsProjects: [central: [project: 'team/project.yaml'], east: [project: 'team/project.yaml', profile: 'second']],
            stages: [test: [production: false]]
        ])

        expect:
        select([target: 'team'], false).deployment().deploymentId == 'orders'
        select(operations: 'east').context().profile() == 'second'

        when:
        select(target: 'team/project.yaml')

        then:
        def failure5 = thrown(OperationFailure)
        failure5.cause.message.contains('Ambiguous target path')
    }

    def 'invalid selectors, missing registrations and descriptor policy overrides fail before retrieval'() {
        given:
        catalog(['orders'], ['central', 'east'])
        project('ops/central/project.yaml', ['test'], ['default'], [
            shared: [[path: 'ops/central/endpoint.database.yaml', key: 'same-database']]
        ])
        project('ops/east/project.yaml', ['test'], ['default'], [
            shared: [[path: 'ops/east/endpoint.database.yaml', key: 'same-database']]
        ])
        deployment('copy', 'copy.yaml')

        when:
        select(target: '.', deployment: 'orders')

        then:
        def failure6 = thrown(OperationFailure)
        failure6.cause.message.contains('Select only one positional target')

        when:
        select(target: 'copy.yaml')

        then:
        def failure7 = thrown(OperationFailure)
        failure7.cause.message.contains('not a registered target')

        when:
        Files.delete(root.resolve('workloads/orders/descriptor.yaml'))
        select(deployment: 'orders')

        then:
        def missing = thrown(OperationFailure)
        missing.cause.advice().contains('workloads/orders/descriptor.yaml')

        when:
        deployment('orders', 'workloads/orders/descriptor.yaml', [operationsContext: 'east'])
        select()

        then:
        def bad = thrown(OperationFailure)
        bad.cause.advice().contains('unknown member')
        Files.notExists(root.resolve('.schelm'))
    }

    def 'publication cannot replace a registered neighbor input inside the selected deployment directory'() {
        given:
        catalog(['orders', 'billing'], ['central'])
        deployment('billing', 'workloads/billing/descriptor.yaml',
                [models: [application: 'workloads/orders/output/billing-input.yaml']])
        file('workloads/orders/output/billing-input.yaml', [version: '1'])
        Path prior = root.resolve('workloads/orders/output/previous.yaml')
        Files.writeString(prior, 'reviewed output')
        Path input = root.resolve('workloads/orders/output/billing-input.yaml')
        def before = Files.readString(input)
        def request = new GitOpsTarget(temp, root.toString(), null, 'orders', null, null, 'test')

        when:
        GitOpsRenderer.renderTo(request, 'checkout/workloads/orders/output', new PrintWriter(new StringWriter()),
                new RenderOutputPolicy())

        then:
        def rejected = thrown(OperationFailure)
        rejected.stage() == OperationFailure.Stage.OUTPUT_PROTECTION
        Files.readString(input) == before
        Files.readString(prior) == 'reviewed output'
        Files.notExists(root.resolve('.schelm'))
    }

    def 'an explicit output in a shared or nested deployment directory needs a declared output base'() {
        given:
        deployment('orders', 'team/orders.yaml')
        deployment('billing', neighbor)
        project('ops.schelm.yaml')
        file('schelm-repo.yaml', [
            deployments: [
                orders: [descriptor: 'team/orders.yaml', operationsContext: 'central'],
                billing: [descriptor: neighbor, operationsContext: 'central']
            ],
            operationsProjects: [central: [project: 'ops.schelm.yaml']],
            stages: [test: [production: false]]
        ])
        def request = new GitOpsTarget(root, null, null, 'orders', null, null, 'test')

        when:
        GitOpsRenderer.renderTo(request, destination, new PrintWriter(new StringWriter()), new RenderOutputPolicy())

        then:
        def rejected = thrown(OperationFailure)
        rejected.stage() == OperationFailure.Stage.OUTPUT_PROTECTION
        Files.notExists(root.resolve(destination))

        where:
        neighbor                     | destination
        'team/billing.yaml'          | 'team/rendered'
        'team/billing/billing.yaml'  | 'team/billing/rendered'
    }

    def 'configured output cannot replace a neighbor’s undeclared publication'() {
        given:
        catalog(['orders', 'billing'], ['central'])
        deployment('orders', 'workloads/orders/descriptor.yaml', [render: [output: 'workloads/billing/legacy']])
        Path prior = root.resolve('workloads/billing/legacy/test/application.yaml')
        Files.createDirectories(prior.parent)
        Files.writeString(prior, 'reviewed billing output')
        def request = new GitOpsTarget(root, null, null, 'orders', null, null, 'test')

        when:
        GitOpsRenderer.renderTo(request, null, new PrintWriter(new StringWriter()), new RenderOutputPolicy())

        then:
        def rejected = thrown(OperationFailure)
        rejected.stage() == OperationFailure.Stage.OUTPUT_PROTECTION
        Files.readString(prior) == 'reviewed billing output'
    }

    def 'each publication footprint preserves a nested Git checkout'() {
        given:
        catalog(['orders'], ['central'])
        Path marker = root.resolve("workloads/orders/${directory}/nested/.git")
        Files.createDirectories(marker.parent)
        Files.writeString(marker, 'gitdir: /test/fixture/worktrees/nested')
        def request = new GitOpsTarget(root, null, null, 'orders', null, null, 'test')

        when:
        GitOpsRenderer.renderTo(request, 'workloads/orders/output', new PrintWriter(new StringWriter()),
                new RenderOutputPolicy())

        then:
        def rejected = thrown(OperationFailure)
        rejected.stage() == OperationFailure.Stage.OUTPUT_PROTECTION
        rejected.cause.message.contains('would replace a Git checkout')
        Files.isRegularFile(marker)

        where:
        directory << ['output', '.output.schelm-staging', '.output.schelm-backup']
    }

    def 'the callable host rejects an explicitly blank path'() {
        given:
        catalog(['orders'], ['central'])
        def request = new GitOpsTarget(temp, root.toString(), null, 'orders', null, null, 'test')

        when:
        select(checkout: ' ')

        then:
        def checkoutFailure = thrown(OperationFailure)
        checkoutFailure.stage() == OperationFailure.Stage.DESCRIPTOR

        when:
        GitOpsRenderer.renderTo(request, ' ', new PrintWriter(new StringWriter()), new RenderOutputPolicy())

        then:
        def outputFailure = thrown(OperationFailure)
        outputFailure.stage() == OperationFailure.Stage.OUTPUT_PROTECTION
        outputFailure.cause.message.contains('output path must not be blank')
        Files.notExists(root.resolve('.schelm'))
    }

    def 'a standalone template can author a registered context under its deployment directory'() {
        given:
        deployment('orders', 'team/orders.yaml')
        project('team/ops/project.yaml')
        file('schelm-repo.yaml', [
            deployments: [orders: [descriptor: 'team/orders.yaml', operationsContext: 'central']],
            operationsProjects: [central: [project: 'team/ops/project.yaml']],
            stages: [test: [production: false]]
        ])
        def plan = select(operations: 'central')
        Path template = root.resolve('team/ops/test.yaml')

        when:
        RenderOutputPolicy.protectPath(template, plan.protectedPaths(template, CheckoutSelection.Publication.TEMPLATE))

        then:
        noExceptionThrown()
    }

    def 'repository configuration rejects incomplete catalogs and unknown or duplicate members'() {
        when:
        file('schelm-repo.yaml', [deployments: [:], stages: [test: [production: false]]])
        select()

        then:
        def incomplete = thrown(OperationFailure)
        incomplete.cause.message.contains('Declare both deployments and operationsProjects')

        when:
        Files.writeString(root.resolve('schelm-repo.yaml'), 'stages: {test: {production: false}}\nlockDirectory: pins\nlockDirectory: other\n')
        select()

        then:
        def duplicate = thrown(OperationFailure)
        duplicate.cause.advice().contains('schelm-repo.yaml: expected a YAML mapping')

        when:
        file('schelm-repo.yaml', [stages: [test: [production: false]], unknown: true])
        select()

        then:
        def unknown = thrown(OperationFailure)
        unknown.cause.advice().contains('schelm-repo.yaml: unknown member under <root>')
    }

    def 'an Operations source must be in the registered source root even if it is in the same checkout'() {
        given:
        catalog(['orders'], ['central'])
        project('ops/central/project.yaml', ['test'], ['default'], [
            shared: [[path: 'ops/outside.database.yaml', key: 'main']]
        ])

        when:
        select()

        then:
        def failure = thrown(OperationFailure)
        failure.cause.message.contains('outside the registered sourceRoot')
    }

    @Tag('documentary')
    @See([
        'https://github.com/schelm-io/schelm/blob/main/docs/contracts/independent-operations.md#granting-application-operations-changes',
        'https://github.com/schelm-io/schelm/blob/main/docs/adopter-journey/gitops-repositories.md#central-operations-with-bounded-application-inputs'
    ])
    @Issue('https://github.com/schelm-io/schelm/issues/144')
    def 'a deployment uses its repository grant and standalone Operations uses the shared plan'() {
        given:
        mixed([additions: true, replacements: true, replaceHandles: ['pg-archive'], assignments: true],
                'central', null, [], 'dev')
        def fragment = [path: 'workloads/orders/ops-inputs/dedicated.database.yaml', key: 'orders-dedicated']
        def replacement = [path: 'workloads/orders/ops-inputs/faster-archive.database.yaml',
                           key: 'pg-archive', replaces: ['pg-archive']]
        deployment('orders', 'workloads/orders/descriptor.yaml', [operationsChanges: [dev: [
                fragments: [fragment, replacement], assignments: 'workloads/orders/ops-inputs/assignments.yaml'
        ]]])

        expect:
        select().applicationOperations().fragments()*.key() == ['orders-dedicated', 'pg-archive']
        select().applicationOperations().fragments().last().replacementSource().members() ==
                ['operationsChanges', 'dev', 'fragments', '1', 'replaces']
        root.relativize(select().assignment()).toString() == 'workloads/orders/ops-inputs/assignments.yaml'
        select(operations: 'central').applicationOperations().fragments().empty
        select(operations: 'central').assignment() == null
    }

    def 'selected contribution requests fail before resolving a Package'() {
        given:
        mixed(grant, context, repositoryAssignment, stageClaims)
        deployment('orders', 'workloads/orders/descriptor.yaml', [operationsChanges: [test: changes]])
        def request = new GitOpsTarget(root, null, null, 'orders', null, null, 'test')

        when:
        GitOpsRenderer.resolve(request, null)

        then:
        def rejected = thrown(OperationFailure)
        rejected.stage() == OperationFailure.Stage.DESCRIPTOR
        rejected.cause.message.contains(reason)
        Files.notExists(root.resolve('.schelm'))
        select(operations: context).applicationOperations().fragments().empty

        where:
        grant                                            | context   | repositoryAssignment | stageClaims | changes                                      | reason
        [:]                                              | 'central' | null                 | []          | [fragments: [mixedFragment()]]               | 'addition of pg-archive denied'
        [additions: true]                                | 'east'    | null                 | []          | [fragments: [mixedFragment()]]               | 'applicationOperations.east.orders.test'
        [replacements: true, replaceHandles: []]         | 'central' | null                 | []          | [fragments: [mixedFragment(true)]]           | 'replacement of pg-archive denied'
        [replacements: true]                             | 'central' | null                 | ['pg-archive'] | [fragments: [mixedFragment(true)]]        | 'reserved by an Operations stage replacement'
        [:]                                              | 'central' | null                 | []          | [assignments: 'workloads/orders/ops-inputs/assignments.yaml'] | 'assignment denied'
        [assignments: true]                              | 'central' | 'team/roles.yaml'    | []          | [assignments: 'workloads/orders/ops-inputs/assignments.yaml'] | 'conflicts with schelm-repo.yaml'
        [additions: true]                                | 'central' | null                 | []          | [fragments: [mixedFragment() + [path: 'team/other.database.yaml']]] | 'below granted sourceRoot'
    }

    def 'a mixed source cannot cross a nested checkout or alias a shared input'() {
        given:
        mixed([additions: true])
        Path payload = root.resolve('workloads/orders/ops-inputs/extra.database.yaml')
        Files.createDirectories(payload.parent)
        deployment('orders', 'workloads/orders/descriptor.yaml', [operationsChanges: [test: [
                fragments: [[path: root.relativize(payload).toString(), key: 'another']]
        ]]])
        file('ops/central/test.yaml', [:])
        Files.createLink(payload, root.resolve('ops/central/test.yaml'))

        when:
        select()

        then:
        def alias = thrown(OperationFailure)
        alias.cause.message.contains('select the same file')

        when:
        Files.delete(payload)
        Files.createDirectory(payload.parent.resolve('.git'))
        select()

        then:
        def nested = thrown(OperationFailure)
        nested.cause.cause.message.contains('crosses a nested Git checkout')
    }

    def 'a selected grant input cannot share physical identity with a foreign registered input'() {
        given:
        catalog(['orders', 'billing'], ['central'], [
                activeStage: 'test',
                stages: [test: [production: false], staging: [production: false]],
                applicationOperations: [central: [orders: [test: [
                        sourceRoot: 'workloads/orders/ops-inputs', additions: true, assignments: true
                ]]]]
        ])
        project('ops/central/project.yaml', ['test', 'staging'], ['default'], [
                routes: [[suffix: '.database.yaml', root: 'postgres']],
                stages: [
                        test: [environment: 'ops/central/test.yaml'],
                        staging: [environment: 'ops/central/staging.yaml', fragments: [
                                [path: 'ops/central/staging.database.yaml', key: 'staging-db']
                        ]]
                ]
        ])
        deployment('orders', 'workloads/orders/descriptor.yaml', [operationsChanges: [test: request]])
        Path granted = root.resolve(grantedPath)
        Path foreign = Files.createFile(root.resolve(foreignPath))
        Files.createDirectories(granted.parent)
        Files.createLink(granted, foreign)

        when:
        select(deployment: 'orders')

        then:
        def alias = thrown(OperationFailure)
        alias.stage() == OperationFailure.Stage.MODEL_SOURCES
        alias.cause.message.contains('select the same file')
        alias.cause.source().path == grantedPath
        alias.cause.relatedSource().path == foreignPath
        Files.notExists(root.resolve('.schelm'))

        when:
        Files.delete(granted)

        then:
        select(deployment: 'orders').registration().id() == 'orders'

        when:
        Files.copy(foreign, granted)

        then:
        select(deployment: 'orders').registration().id() == 'orders'
        select(deployment: 'billing').registration().id() == 'billing'
        select(operations: 'central').registration() == null

        where:
        grantedPath                                        | foreignPath                         | request
        'workloads/orders/ops-inputs/extra.database.yaml'   | 'ops/central/staging.database.yaml' | [fragments: [[path: grantedPath, key: 'extra']]]
        'workloads/orders/ops-inputs/assignment.yaml'       | 'workloads/billing/app.yaml'        | [assignments: grantedPath]
    }

    def 'a grant root cannot overlap Operations inputs or another deployment grant'() {
        given:
        catalog(['orders', 'billing'], ['central'], [applicationOperations: [central: [
                orders: [test: [sourceRoot: ordersRoot]], billing: [test: [sourceRoot: 'workloads/orders/grant/child']]
        ]]])

        when:
        select(deployment: 'orders')

        then:
        def failure = thrown(OperationFailure)
        failure.cause.message.contains(reason)

        where:
        ordersRoot                  | reason
        'ops/central/contributions' | 'overlaps protected checkout path ops/central'
        'workloads/orders/grant'    | 'overlaps applicationOperations.central.'
    }

    def 'a deployment cannot publish over its mixed input directory'() {
        given:
        mixed([additions: true])
        def input = 'workloads/orders/ops-inputs/reviewed.database.yaml'
        file(input, [host: 'reviewed'])
        deployment('orders', 'workloads/orders/descriptor.yaml', [operationsChanges: [test: [
                fragments: [[path: input, key: 'reviewed']]
        ]]])
        def request = new GitOpsTarget(root, null, null, 'orders', null, null, 'test')

        when:
        GitOpsRenderer.renderTo(request, 'workloads/orders/ops-inputs', new PrintWriter(new StringWriter()),
                new RenderOutputPolicy())

        then:
        def failure = thrown(OperationFailure)
        failure.stage() == OperationFailure.Stage.OUTPUT_PROTECTION
        Files.readString(root.resolve(input)).contains('reviewed')
        Files.notExists(root.resolve('.schelm'))
    }

    private static Map mixedFragment(boolean replacement = false) {
        [path: 'workloads/orders/ops-inputs/archive.database.yaml', key: 'pg-archive'] +
                (replacement ? [replaces: ['pg-archive']] : [:])
    }

    private void mixed(Map grant, String context = 'central', String assignment = null, List<String> claims = [],
                       String stage = 'test') {
        def registration = [descriptor: 'workloads/orders/descriptor.yaml', operationsContext: context]
        if (assignment) registration.assignments = [(stage): assignment]
        file('schelm-repo.yaml', [
                deployments: [orders: registration],
                operationsProjects: [central: [project: 'ops/central/project.yaml'], east: [project: 'ops/east/project.yaml']],
                stages: [(stage): [production: false]],
                applicationOperations: [central: [orders: [(stage): [sourceRoot: 'workloads/orders/ops-inputs'] + grant]]]
        ])
        project('ops/east/project.yaml')
        project('ops/central/project.yaml', [stage], ['default'], [
                routes: [[suffix: '.database.yaml', root: 'postgres']],
                stages: [(stage): [environment: "ops/central/${stage}.yaml", fragments: claims.collect {
                    [path: 'ops/central/override.database.yaml', key: it, replaces: [it]]
                }]]
        ])
    }

    @Tag('documentary')
    @See('https://github.com/schelm-io/schelm/blob/main/docs/contracts/independent-operations.md#promoting-one-application-patch-through-stage-branches')
    @Issue('https://github.com/schelm-io/schelm/issues/144')
    def 'one stage assertion governs all targets and resolves production lock policy'() {
        given:
        catalog(['orders'], ['central'], [
            activeStage: 'prod',
            stages: [dev: [production: false], prod: [production: true], approval: [production: false, lock: 'required']]
        ])
        project('ops/central/project.yaml', ['dev', 'prod', 'approval'])

        expect:
        select().stageName() == 'prod'
        select(operations: 'central', stage: 'prod').lockMode() == LockMode.REQUIRED
        select().applicationLock() == root.resolve('locks/prod/deployments/orders.lock')

        when:
        select(stage: 'dev')

        then:
        def failure8 = thrown(OperationFailure)
        failure8.cause.message.contains('conflicts with activeStage')

        when:
        catalog(['orders'], ['central'], [stages: [dev: [production: false], approval: [production: false, lock: 'required']]])
        project('ops/central/project.yaml', ['dev', 'approval'])
        select()

        then:
        def failure9 = thrown(OperationFailure)
        failure9.cause.message.contains('Select a stage with -s/--stage: [approval, dev]')

        expect:
        select(stage: 'approval').lockMode() == LockMode.REQUIRED

        when:
        catalog(['orders'], ['central'], [stages: [prod: [production: true, lock: 'optional']]])
        select()

        then:
        def failure10 = thrown(OperationFailure)
        failure10.cause.advice().contains('Production requires a lock')
    }

    def 'nearest linked worktree marker wins and a target cannot cross nested Git scope'() {
        given:
        catalog(['orders'], ['central'])
        Files.writeString(root.resolve('.git'), 'gitdir: /test/fixture/worktrees/detached\n')
        Files.createDirectory(root.resolve('workloads/orders/nested'))
        Files.createDirectory(root.resolve('workloads/orders/nested/.git'))

        expect:
        select(cwd: root.resolve('workloads/orders')).checkout() == root

        when:
        select(checkout: 'workloads/orders')

        then:
        def failure11 = thrown(OperationFailure)
        failure11.cause.message.contains('--checkout must name the checkout root')

        when:
        select(cwd: root.resolve('workloads/orders/nested'))

        then:
        def missing = thrown(OperationFailure)
        missing.cause.advice().contains('schelm-repo.yaml')
        missing.cause.cause.message.contains('nested/schelm-repo.yaml')

        when:
        deployment('orders', 'workloads/orders/descriptor.yaml', [models: [application: 'workloads/orders/nested/app.yaml']])
        select()

        then:
        def failure12 = thrown(OperationFailure)
        failure12.cause.message.contains('crosses a nested Git checkout')
    }

    def 'an actual detached linked worktree selects its registered files'() {
        given:
        catalog(['orders'], ['central'], [
            stages: [dev: [production: false], prod: [production: true]],
            deployments: [orders: [descriptor: 'workloads/orders/descriptor.yaml',
                                   operationsContext: 'central', eligibleStages: ['dev']]]
        ])
        project('ops/central/project.yaml', ['dev', 'prod'])
        git(root, 'init')
        git(root, 'add', '.')
        git(root, '-c', 'user.name=ScHelm Test', '-c', 'user.email=test@example.invalid',
                '-c', 'commit.gpgsign=false', 'commit', '-m', 'Fixture')
        Path linked = temp.resolve('prod')
        git(root, 'worktree', 'add', '--detach', linked.toString())

        expect:
        Files.isRegularFile(linked.resolve('.git'))
        select(cwd: linked.resolve('workloads/orders')).checkout() == linked.toRealPath()
        select(cwd: temp, target: 'prod/workloads/orders').deployment().deploymentId == 'orders'
        select(cwd: linked).stageName() == 'dev'
        select(cwd: linked, operations: 'central', stage: 'prod').stageName() == 'prod'
    }

    private static void git(Path cwd, String... args) {
        def process = new ProcessBuilder(['git'] + args.toList()).directory(cwd.toFile()).redirectErrorStream(true).start()
        String output = process.inputStream.text
        assert process.waitFor() == 0 : output
    }

    def 'aliases outside the checkout and overlapping physical inputs fail before retrieval'() {
        given:
        catalog(['orders'], ['central'])
        Files.createSymbolicLink(root.resolve('workloads/orders/app.yaml'), temp)

        when:
        select()

        then:
        def failure13 = thrown(OperationFailure)
        failure13.cause.message.contains('outside the checkout')

        when:
        Files.delete(root.resolve('workloads/orders/app.yaml'))
        Files.writeString(root.resolve('ops/central/test.yaml'), '{}')
        Files.createLink(root.resolve('workloads/orders/app.yaml'), root.resolve('ops/central/test.yaml'))
        select()

        then:
        def failure14 = thrown(OperationFailure)
        failure14.cause.message.contains('same file')
    }

    def 'explicit scope forests select declared ancestry and allow sharing between deployments'() {
        given:
        catalog(['orders', 'billing', 'sandbox'], ['central'])
        file('defaults/shared.yaml', [:])
        file('defaults/leaf.yaml', [:])
        file('schelm-repo.yaml', [
            stages: [test: [production: false]],
            operationsProjects: [central: [project: 'ops/central/project.yaml']],
            deployments: [
                orders: [descriptor: 'workloads/orders/descriptor.yaml', operationsContext: 'central', scope: 'service'],
                billing: [descriptor: 'workloads/billing/descriptor.yaml', operationsContext: 'central', scope: 'other'],
                sandbox: [descriptor: 'workloads/sandbox/descriptor.yaml', operationsContext: 'central']
            ],
            scopes: [
                service: [parent: 'division', defaults: 'defaults/leaf.yaml'],
                other: [defaults: 'defaults/shared.yaml'],
                division: [parent: 'company'],
                company: [defaults: 'defaults/shared.yaml']
            ]
        ])
        // Selection needs neighbouring path declarations, even when their Models are absent or invalid.
        Files.writeString(root.resolve('workloads/billing/app.yaml'), 'unrelated: [')

        expect:
        select(target: 'workloads/orders').lineage()*.id() == ['company', 'division', 'service']
        select(deployment: 'orders').defaults() == [Path.of('defaults/shared.yaml'), Path.of('defaults/leaf.yaml')]
        select(deployment: 'billing').defaults() == [Path.of('defaults/shared.yaml')]
        select(deployment: 'sandbox').lineage().empty
        select(operations: 'central').lineage().empty
    }

    def 'static scope catalogue rejects #problem'() {
        given:
        catalog(['orders'], ['central'])
        Path config = root.resolve('schelm-repo.yaml')
        Files.writeString(config, """stages: {test: {production: false}}
operationsProjects:
  central: {project: ops/central/project.yaml}
deployments:
  orders:
    descriptor: workloads/orders/descriptor.yaml
    operationsContext: central${membership}
scopes: ${scopes}
""")

        when:
        select(operations: 'central')

        then:
        def failure = thrown(OperationFailure)
        failure.stage() == (problem == 'a missing file' ? OperationFailure.Stage.MODEL_SOURCES : OperationFailure.Stage.DESCRIPTOR)
        def diagnostic = failure.cause
        (diagnostic instanceof DescriptorProblem ? diagnostic.advice() : diagnostic.message).contains(expected)

        where:
        problem                 | scopes                                | membership              | expected
        'invalid scope IDs'     | '{bad.name: {}}'                      | ''                      | 'scopes[1] has an invalid name'
        'an unknown parent'     | '{leaf: {parent: missing}}'           | ''                      | 'scopes.leaf.parent'
        'an unknown membership' | '{}'                                  | '\n    scope: missing'  | 'deployments.orders.scope'
        'a cycle'               | '{a: {parent: b}, b: {parent: a}}'     | ''                      | 'cycle in scope parents'
        'duplicate IDs'         | '{leaf: {}, leaf: {}}'                | ''                      | 'duplicate members'
        'a non-map graph'       | '[]'                                  | ''                      | 'scopes'
        'a blank file name'     | '{a: {defaults: " "}}'                | ''                      | 'scopes.a.defaults'
        'a null file name'      | '{a: {defaults: null}}'               | ''                      | 'scopes[1].defaults must be text'
        'a missing file'        | '{a: {defaults: missing.yaml}}'       | ''                      | 'scopes.a.defaults'
        'traversal'             | '{a: {defaults: defaults/../a.yaml}}' | ''                      | 'scopes.a.defaults'
        'an absolute path'      | '{a: {defaults: /a.yaml}}'            | ''                      | 'scopes.a.defaults'
    }

    def 'defaults may not alias checkout paths or repeat one physical file on a selected lineage'() {
        given:
        catalog(['orders'], ['central'])
        Path config = root.resolve('schelm-repo.yaml')
        String catalog = '''stages: {test: {production: false}}
operationsProjects:
  central: {project: ops/central/project.yaml}
deployments:
  orders: {descriptor: workloads/orders/descriptor.yaml, operationsContext: central, scope: service}
'''
        file('default.yaml', [:])
        Path source = root.resolve('default.yaml')
        Path link = root.resolve('linked.yaml')
        Files.createSymbolicLink(link, source)
        String scopes = '\nscopes: {company: {defaults: default.yaml}, service: {parent: company, defaults: linked.yaml}}\n'
        Files.writeString(config, catalog + scopes)

        when:
        select()

        then:
        def alias = thrown(OperationFailure)
        alias.cause.message.contains('scopes.service.defaults')

        when:
        Files.delete(link)
        Files.createSymbolicLink(link, Files.writeString(temp.resolve('outside.yaml'), '{}'))
        select()

        then:
        def escape = thrown(OperationFailure)
        escape.cause.cause.message.contains('outside the checkout')

        when:
        Files.delete(link)
        Files.createLink(link, source)
        select()

        then:
        def repeated = thrown(OperationFailure)
        repeated.cause.message.contains('same file')

        when:
        Files.writeString(config, catalog + scopes.replace('linked.yaml', './default.yaml'))
        select()

        then:
        def duplicate = thrown(OperationFailure)
        duplicate.cause.message.contains('same file')
    }

    def 'an unselected defaults file must be physically separate from another deployment Model'() {
        given:
        catalog(['orders', 'billing'], ['central'], [scopes: [other: [defaults: 'linked.yaml']]])
        file('workloads/billing/app.yaml', [:])
        Files.createLink(root.resolve('linked.yaml'), root.resolve('workloads/billing/app.yaml'))

        when:
        select(deployment: 'orders')

        then:
        def failure = thrown(OperationFailure)
        def collision = failure.cause
        collision.message.contains('same file')
        collision.source().path == 'linked.yaml'
        collision.relatedSource().path == 'workloads/billing/app.yaml'
    }

    def 'defaults may not alias another stage grant of the selected deployment'() {
        given:
        catalog(['orders'], ['central'], [
            stages: [test: [production: false], staging: [production: false]],
            scopes: [other: [defaults: 'linked.yaml']],
            applicationOperations: [central: [orders: [staging: [
                sourceRoot: 'workloads/orders/grant', assignments: true
            ]]]]
        ])
        project('ops/central/project.yaml', ['test', 'staging'])
        String grant = 'workloads/orders/grant/assignments.yaml'
        deployment('orders', 'workloads/orders/descriptor.yaml', [operationsChanges: [staging: [assignments: grant]]])
        file(grant, [:])
        Files.createLink(root.resolve('linked.yaml'), root.resolve(grant))

        when:
        select(deployment: 'orders', stage: 'test')

        then:
        def failure = thrown(OperationFailure)
        failure.stage() == OperationFailure.Stage.MODEL_SOURCES
        failure.cause.source().path == 'linked.yaml'
        failure.cause.relatedSource().path == grant
    }

    def 'defaults may not alias an archive declared in a local Maven repository'() {
        given:
        catalog(['orders'], ['central'], [scopes: [other: [defaults: 'linked.yaml']]])
        deployment('orders', 'workloads/orders/descriptor.yaml', [
            applicationPackage: [id: 'orders', version: '1', location: 'maven:example:orders:1'],
            repository: root.resolve('repository').toUri().toString()
        ])
        Path archive = root.resolve('repository/example/orders/1/orders-1.zip')
        Files.createDirectories(archive.parent)
        Files.createLink(root.resolve('linked.yaml'), Files.writeString(archive, 'archive payload is never read'))

        when:
        select(operations: 'central')

        then:
        def failure = thrown(OperationFailure)
        failure.stage() == OperationFailure.Stage.MODEL_SOURCES
        failure.cause.source().path == 'linked.yaml'
        failure.cause.relatedSource().path == 'repository/example/orders/1/orders-1.zip'
    }

    def 'selection diagnoses unselected defaults that physically alias the Operations lock'() {
        given:
        catalog(['orders'], ['central'], [scopes: [other: [defaults: 'linked.yaml']]])
        file('locks/test/operations/central.lock', [previous: 'publication'])
        Path lock = root.resolve('locks/test/operations/central.lock')
        Path layer = Files.createLink(root.resolve('linked.yaml'), lock)
        byte[] previous = Files.readAllBytes(lock)
        def request = new GitOpsTarget(root, null, null, null, 'central', null, 'test')

        when:
        GitOpsRenderer.resolve(request, null, true)

        then:
        def failure = thrown(OperationFailure)
        failure.stage() == OperationFailure.Stage.DESCRIPTOR
        failure.cause.message.contains('scopes.other.defaults')
        failure.cause.message.contains('linked.yaml')
        failure.cause.message.contains('locks/test/operations/central.lock')
        Files.readAllBytes(lock) == previous
        Files.isSameFile(lock, layer)
    }

    def 'an unresolvable neighboring render path does not prevent defaults selection'() {
        given:
        catalog(['orders', 'billing'], ['central'], [scopes: [company: [defaults: 'defaults.yaml']]])
        deployment('billing', 'workloads/billing/descriptor.yaml', [render: [output: 'bad' + Character.toString(0) + 'path']])
        file('defaults.yaml', [:])

        expect:
        select(deployment: 'orders').registration().id() == 'orders'
    }

    def 'defaults may not be stored in the technical Package state'() {
        given:
        catalog(['orders'], ['central'], [scopes: [other: [defaults: 'defaults/input.yaml']]])
        file('defaults/input.yaml', [:])
        Files.createSymbolicLink(root.resolve('.schelm'), root.resolve('defaults'))

        when:
        select(operations: 'central')

        then:
        def failure = thrown(OperationFailure)
        failure.cause.message.contains('scopes.other.defaults')
        failure.cause.cause.message.contains('managed checkout state')
    }

    private CheckoutSelection select(Map options = [:], boolean allowOperations = true) {
        CheckoutRepository.select(new GitOpsTarget(options.cwd ?: root, options.checkout, options.target,
                options.deployment, options.operations, null, options.stage),
                allowOperations ? CheckoutRepository.Command.RESOLVE : CheckoutRepository.Command.SCHEMAS).selected()
    }

    private void catalog(List<String> deployments, List<String> operations, Map extra = [:]) {
        def contexts = operations.collectEntries { id -> [(id): [project: "ops/${id}/project.yaml".toString()]] }
        def targets = deployments.collectEntries { id ->
            def descriptor = "workloads/${id}/descriptor.yaml".toString()
            deployment(id, descriptor)
            [(id): [descriptor: descriptor, operationsContext: operations.first()]]
        }
        operations.each { project("ops/${it}/project.yaml") }
        file('schelm-repo.yaml', [deployments: targets, operationsProjects: contexts, stages: [test: [production: false]]] + extra)
    }

    private void deployment(String id, String path, Map extra = [:]) {
        file(path, [deploymentId: id, applicationPackage: pkg('application'),
                    models: [application: root.relativize(root.resolve(path).resolveSibling('app.yaml')).toString()]] + extra)
    }

    private void project(String path, List<String> stages = ['test'], List<String> profiles = ['default'], Map extra = [:]) {
        def directory = Path.of(path).parent ?: Path.of('')
        file(path, [
            profiles: profiles.collectEntries { [(it): [package: pkg(it)]] },
            stages: stages.collectEntries { [(it): [environment: directory.resolve(it + '.yaml').toString()]] }
        ] + extra)
    }

    private static Map pkg(String id) { [id: id, version: '1.0', location: "packages/${id}.zip".toString()] }

    private void file(String target, Map values) {
        Path path = root.resolve(target)
        Files.createDirectories(path.parent)
        Files.writeString(path, ManifestYaml.dump(values))
    }
}
