// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.sun.net.httpserver.HttpServer
import io.schelm.artifact.Artifact
import io.schelm.artifact.ArtifactChecks
import io.schelm.artifact.ArtifactSnapshot
import io.schelm.cli.CheckoutRepository.Command
import io.schelm.targets.yaml.KubernetesDuplicateCheck
import io.schelm.targets.yaml.ManifestYaml
import spock.lang.Issue
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class ReleaseSelectionSpec extends Specification {
    @TempDir Path root

    static final String RELEASE = 'releases/records.yaml'
    static final String API = 'workloads/api/deployment.yaml'
    static final String SYNC = 'workloads/sync/deployment.yaml'
    static final String PREVIEW = 'workloads/preview/deployment.yaml'
    static final String OPS = 'ops/project.yaml'

    def setup() {
        root = root.toRealPath()
        writeCheckout()
    }

    @Issue('https://github.com/schelm-io/schelm/issues/148')
    def 'select a release explicitly and keep member and Operations scopes'() {
        given:
        file('workloads/api/application.yaml', [serviceName: 'records-api'])
        file('workloads/sync/application.yaml', [serviceName: 'records-sync'])
        file('workloads/preview/application.yaml', [version: '2.7.3', serviceName: 'records-preview'])
        file('ops/test.yaml', [clusterLabel: 'records-test'])

        when:
        def group = select(Command.RESOLVE, release: 'records').release()

        then:
        group.registration().selection() == root.resolve(RELEASE)
        group.stage().name == 'test'
        group.version() == '2.7.4'
        group.members().keySet() == ['records-api', 'records-sync'] as Set
        group.members()['records-api'].application().location() == 'maven:example.records:api:2.7.4'
        group.members()['records-sync'].application().location() == 'maven:example.records:sync:2.7.4'
        group.lock() == root.resolve('locks/test/releases/records.lock')
        group.members().values()*.operatorLock().unique() == [root.resolve('locks/test/operations/platform.lock')]

        and:
        select(Command.SCHEMAS, target: API).selected().schemaDirectory() == root.resolve('schemas/test/deployments/records-api')
        select(Command.INSPECT, deployment: 'records-sync').selected().descriptor() == root.resolve(SYNC)
        select(Command.INTRINSIC_OPERATIONS).selected().context().id() == 'platform'
        select(Command.INTRINSIC_OPERATIONS).release() == null
        select(Command.INTRINSIC_OPERATIONS, operations: 'platform').selected().registration() == null
        select(Command.RESOLVE, deployment: 'records-preview').selected().application().version() == '2.7.3'
        cli('resolve').err.contains('resolve --release records')
    }

    def 'membership spans scopes and does not include independent deployments in the same scope'() {
        given:
        writeCheckout(repo() + [scopes: [api: [:], sync: [:]], deployments: [
                'records-api': deployment(API, 'platform') + [scope: 'api'],
                'records-sync': deployment(SYNC, 'platform') + [scope: 'sync'],
                'records-preview': deployment(PREVIEW, 'platform') + [scope: 'api']
        ]])

        expect:
        def group = select(Command.RESOLVE, release: 'records').release()
        group.members().keySet() == ['records-api', 'records-sync'] as Set
        group.members()['records-api'].lineage()*.id() == ['api']
        group.members()['records-sync'].lineage()*.id() == ['sync']
        select(Command.RESOLVE, deployment: 'records-preview').selected().lineage()*.id() == ['api']
    }

    def 'invalid expected membership is rejected before resolving (#caseName)'() {
        given:
        file('schelm-repo.yaml', repo() + [releases: releases])

        expect:
        def result = cli('resolve', '--release', 'records')
        result.code == 3
        result.err.contains(message)
        Files.notExists(root.resolve('.schelm'))

        where:
        caseName   | releases                                                                                         | message
        'empty'    | [records: [selection: RELEASE, members: []]]                                                      | 'members'
        'unknown'  | [records: [selection: RELEASE, members: ['missing']]]                                             | 'registered deployment'
        'repeated' | [records: [selection: RELEASE, members: ['records-api', 'records-api']]]                          | 'repeats member records-api'
        'shared'   | [records: [selection: RELEASE, members: ['records-api']], other: [selection: 'other.yaml', members: ['records-api']]] | 'belongs to both'
        'file'     | [records: [selection: API, members: ['records-api']]]                                              | 'select the same file'
        'traverse' | [records: [selection: '../records.yaml', members: ['records-api']]]                               | 'must not traverse parents'
        'state'    | [records: [selection: '.schelm/records.yaml', members: ['records-api']]]                          | 'outside managed paths'
    }

    def 'release file rejects missing and extra members together and rejects YAML duplicates'() {
        when:
        file(RELEASE, [version: '2.7.4', members: ['records-api': releasePackage('api'), unknown: releasePackage('other')]])
        def mismatch = cli('resolve', '--release', 'records')

        then:
        mismatch.err.contains('missing [records-sync], extra [unknown]')

        when:
        file(RELEASE, '''version: '2.7.4'
members:
  records-api: {id: records-api, location: artifacts/api.zip}
  records-api: {id: records-api, location: artifacts/other.zip}
  records-sync: {id: records-sync, location: artifacts/sync.zip}
''')
        def repeated = cli('resolve', '--release', 'records')

        then:
        repeated.err.contains('duplicate')
        repeated.err.contains(RELEASE)
        Files.notExists(root.resolve('.schelm'))

        when:
        Files.writeString(root.resolve('schelm-repo.yaml'), '\nreleases: {}\n', java.nio.file.StandardOpenOption.APPEND)

        then:
        cli('resolve', '--release', 'records').err.contains('duplicate')
    }

    def 'release locators are normalized by the existing resolver'() {
        given:
        file(RELEASE, [version: '2.7.4', repository: root.resolve('maven').toUri().toString(), members: [
                'records-api': [id: 'records-api', module: 'example.records:api'],
                'records-sync': [id: 'records-sync', location: root.resolve('maven/example/records/sync/2.7.4/sync-2.7.4.zip').toUri().toString()]
        ]])

        expect:
        def group = select(Command.RESOLVE, release: 'records').release()
        group.members()['records-api'].application().location() == 'maven:example.records:api:2.7.4'
        group.members()['records-sync'].application().location().startsWith('file:')
        CheckoutRelease.readSources(group.members()['records-api'].repository(), group.registration()).locations() == [
                'records-api': root.resolve('maven/example/records/api/2.7.4/api-2.7.4.zip').toUri(),
                'records-sync': root.resolve('maven/example/records/sync/2.7.4/sync-2.7.4.zip').toUri()
        ]
    }

    def 'release rejects invalid member locators before acquisition (#caseName)'() {
        given:
        writeRelease(['records-api': locator, 'records-sync': releasePackage('sync')])

        expect:
        def result = cli('resolve', '--release', 'records')
        result.err.contains('member records-api')
        result.err.contains(message)
        Files.notExists(root.resolve('.schelm'))

        where:
        caseName      | locator                                                                     | message
        'both'        | [id: 'app', module: 'g:a', location: 'artifacts/api.zip']                      | 'exactly one'
        'no locator'  | [id: 'app']                                                                 | 'exactly one'
        'null'        | [id: 'app', module: null]                                                   | 'exactly one'
        'wrong Maven' | [id: 'app', location: 'maven:g:a:0.1.0']                                    | 'inconsistent version'
        'bad module'  | [id: 'app', module: 'g:a:1']                                                 | 'invalid Application Package locator'
        'bad scheme'  | [id: 'app', location: 'ftp://packages.example.invalid/api.zip']              | 'invalid Application Package locator'
        'escape'      | [id: 'app', location: '../api.zip']                                          | 'invalid Application Package locator'
    }

    def 'group preflight rejects mixed sibling descriptors and leaves intrinsic member selection usable'() {
        given:
        member('records-sync', SYNC, mixed)

        expect:
        cli('resolve', '--release', 'records').err.contains('member records-sync')
        cli('schemas', '--deployment', 'records-api').err.contains('cannot declare applicationPackage, repository or render.output')
        select(Command.INTRINSIC_OPERATIONS, deployment: 'records-api').selected().registration().id() == 'records-api'
        Files.notExists(root.resolve('.schelm'))

        where:
        mixed << [[applicationPackage: null], [repository: 'https://packages.example.invalid/'],
                  [render: [output: null]], [render: [output: 'published/sync']]]
    }

    def 'a standalone pin for any member is rejected for the selected stage'() {
        given:
        file('locks/test/deployments/records-sync.lock', 'stale bytes')

        expect:
        def result = cli('resolve', '--release', 'records', '--write-lock')
        result.err.contains('member records-sync has an independent Application lock')
        Files.readString(root.resolve('locks/test/deployments/records-sync.lock')) == 'stale bytes'
        Files.notExists(root.resolve('locks/test/releases/records.lock'))
    }

    def 'F2 rejects an unsupported sibling before a transfer or Model read'() {
        given:
        def transfers = new AtomicInteger()
        def server = HttpServer.create(new InetSocketAddress('127.0.0.1', 0), 0)
        server.createContext('/') { exchange ->
            transfers.incrementAndGet()
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        String base = "http://127.0.0.1:${server.address.port}"
        writeRelease(['records-api': [id: 'records-api', location: base + '/api.zip'],
                      'records-sync': [id: 'records-sync', location: base + '/sync.zip']])
        member('records-sync', SYNC, [models: [application: 'workloads/sync/application.groovy']])

        when:
        def result = cli('resolve', '--release', 'records')

        then:
        result.err.contains('member records-sync')
        result.err.contains('workloads/sync/application.groovy')
        transfers.get() == 0
        Files.notExists(root.resolve('.schelm'))

        when:
        member('records-sync', SYNC)
        file('workloads/sync/application.yaml', 'model: [not finished')

        then:
        select(Command.RESOLVE, release: 'records').release().members().size() == 2
        select(Command.INSPECT, deployment: 'records-api').selected().descriptor() == root.resolve(API)
        Files.notExists(root.resolve('workloads/api/application.yaml'))
        transfers.get() == 0

        when:
        member('records-preview', PREVIEW, [applicationPackage: independentPackage(),
                                           models: [application: 'workloads/preview/application.groovy']])

        then:
        select(Command.RESOLVE, deployment: 'records-preview').selected().deployment().models.application.endsWith('.groovy')

        cleanup:
        server?.stop(0)
    }

    def 'stage selection intersects all members and intrinsic Operations keeps its own scope'() {
        given:
        def config = repo()
        config.remove('activeStage')
        config.deployments['records-sync'] = deployment(SYNC, 'secondary')
        config.operationsProjects.secondary = [project: 'secondary/project.yaml']
        file('schelm-repo.yaml', config)
        project(OPS, ['test', 'prod'])
        project('secondary/project.yaml', ['prod'])

        expect:
        select(Command.RESOLVE, release: 'records').release().stage().name == 'prod'
        select(Command.RENDER, release: 'records').release().stage().name == 'prod'
        cli('resolve', '--release', 'records', '-s', 'test').err.contains('Eligible member records-sync')
        cli('render', '--release', 'records', '-s', 'test').err.contains('Stage is not configured in Operations context secondary')
        select(Command.INTRINSIC_OPERATIONS, deployment: 'records-api', stage: 'test').selected().stageName() == 'test'

        when:
        file('schelm-repo.yaml', config + [activeStage: 'test'])

        then:
        cli('schemas', '--deployment', 'records-api').err.contains('secondary')
        cli('resolve', '--release', 'records', '-s', 'prod').err.contains('conflicts with activeStage')

        when:
        project(OPS, ['test'])
        file('schelm-repo.yaml', config)

        then:
        cli('resolve', '--release', 'records').err.contains('No configured stage')
    }

    @Issue('https://github.com/schelm-io/schelm/issues/191')
    def 'allowlists select an exact group before admission and keep distinct member and Operations scopes'() {
        given: 'a plain export with a misleading directory name and a secondary context'
        root = Files.createDirectory(root.resolve('prod'))
        def config = repo()
        config.remove('activeStage')
        config.stages = [prod: [production: true], int: [production: false], dev: [production: false]]
        config.deployments['records-sync'] = deployment(SYNC, 'secondary') + [eligibleStages: ['dev', 'int']]
        config.deployments['records-preview'].eligibleStages = ['int']
        config.operationsProjects.secondary = [project: 'secondary/project.yaml']
        writeCheckout(config)
        project(OPS, ['dev', 'int', 'prod'])
        project('secondary/project.yaml', ['dev', 'int'])
        file('workloads/sync/application.yaml', 'model: [not finished')

        expect:
        cli('resolve', '--release', 'records').err.contains('[dev, int, prod]')
        cli('resolve', '--release', 'records', '-s', 'missing').err.contains('Unknown repository stage missing')
        select(Command.RESOLVE, release: 'records', stage: 'prod').release().members().keySet().toList() == ['records-api']
        select(Command.RESOLVE, release: 'records', stage: 'dev').release().members().keySet().toList() == ['records-api', 'records-sync']
        select(Command.SCHEMAS, deployment: 'records-api', stage: 'prod').release().members().keySet().toList() == ['records-api']
        select(Command.INSPECT, deployment: 'records-sync', stage: 'dev').release().members().keySet().toList() == ['records-api', 'records-sync']
        select(Command.RESOLVE, deployment: 'records-preview').selected().stageName() == 'int'
        cli('render', '--deployment', 'records-preview', '-s', 'prod').err.contains('records-preview is excluded')
        cli('schemas', '--deployment', 'records-sync', '-s', 'prod').err.contains('records-sync is excluded')
        cli('ops', 'inspect', '--deployment', 'records-sync', '-s', 'prod').err.contains('records-sync is excluded')
        cli('ops', 'validate', '--deployment', 'records-sync', '-s', 'prod').err.contains('records-sync is excluded')
        select(Command.INTRINSIC_OPERATIONS, operations: 'platform', stage: 'prod').selected().registration() == null
        cli('resolve', '--deployment', 'records-sync', '-s', 'prod').err.contains('resolve --release records')
        cli('render', '-s', 'prod').err.contains('render --release records')
        Files.notExists(root.resolve('.schelm'))

        when: 'the secondary context no longer supports an explicitly allowed stage'
        project('secondary/project.yaml', ['dev'])

        then:
        cli('resolve', '--release', 'records', '-s', 'int').err.contains('Eligible member records-sync')
        cli('schemas', '--deployment', 'records-api', '-s', 'int').err.contains('Operations context secondary')
        select(Command.INTRINSIC_OPERATIONS, deployment: 'records-api', stage: 'int').selected().stageName() == 'int'

        when: 'a fixed stage selects the group but excludes the requested paired member'
        file('schelm-repo.yaml', config + [activeStage: 'prod'])

        then:
        select(Command.RESOLVE, release: 'records').release().stage().name == 'prod'
        cli('schemas', '--deployment', 'records-sync').err.contains('is excluded on stage prod')
        cli('resolve', '--release', 'records', '-s', 'dev').err.contains('conflicts with activeStage')
    }

    @Issue('https://github.com/schelm-io/schelm/issues/191')
    def 'the catalog rejects malformed eligibility and assignments before target selection'() {
        given:
        def config = repo()
        config.deployments['records-sync'].putAll(fields)
        file('schelm-repo.yaml', config)

        expect:
        def failed = cli('resolve', '--operations', 'platform')
        failed.code == 3
        failed.err.contains(message)
        Files.notExists(root.resolve('.schelm'))

        where:
        fields                                               | message
        [eligibleStages: null]                               | 'nonempty list of distinct stage names'
        [eligibleStages: []]                                 | 'nonempty list of distinct stage names'
        [eligibleStages: ['test', 'test']]                    | 'nonempty list of distinct stage names'
        [eligibleStages: 'test']                             | 'nonempty list of distinct stage names'
        [eligibleStages: [true]]                             | 'nonempty list of distinct stage names'
        [eligibleStages: ['future']]                         | 'Unknown stage future'
        [eligibleStages: ['prod'], assignments: [test: 'assignments.yaml']] | 'Assignment stage test is outside'
    }

    @Issue('https://github.com/schelm-io/schelm/issues/191')
    def 'an empty effective group fails and excluded member declarations remain checked'() {
        given:
        def config = repo()
        config.deployments['records-api'].eligibleStages = ['test']
        config.deployments['records-sync'].eligibleStages = ['test']
        config.remove('activeStage')
        file('schelm-repo.yaml', config)

        expect:
        cli('resolve', '--release', 'records', '-s', 'prod').err.contains('No eligible members')

        when: 'one member becomes eligible but an excluded member is missing from the release declaration'
        config.deployments['records-api'].remove('eligibleStages')
        file('schelm-repo.yaml', config)
        writeRelease(['records-api': releasePackage('api')])

        then:
        cli('resolve', '--release', 'records', '-s', 'prod').err.contains('missing [records-sync]')

        when: 'its locator or Model path is invalid'
        writeRelease(['records-api': releasePackage('api'), 'records-sync': [id: 'records-sync', location: '../secret.zip']])

        then:
        cli('resolve', '--release', 'records', '-s', 'prod').err.contains('invalid Application Package locator')

        when:
        writeRelease()
        member('records-sync', SYNC, [models: [application: '../secret.yaml']])

        then:
        cli('resolve', '--release', 'records', '-s', 'prod').err.contains('must not traverse parents')
        Files.notExists(root.resolve('.schelm'))
    }

    @Issue('https://github.com/schelm-io/schelm/issues/191')
    def 'checked publication still protects an excluded member Model at the release footprint'() {
        given:
        def config = repo() + [activeStage: 'prod']
        config.deployments['records-sync'].eligibleStages = ['test']
        file('schelm-repo.yaml', config)
        String authored = 'published/releases/records/.prod.schelm-backup/mock.yaml'
        member('records-sync', SYNC, [models: [application: authored]])
        file(authored, 'invalid: [unopened excluded Model')
        var request = new GitOpsTarget(root, null, null, null, null, 'records', 'prod')
        var release = CheckoutRepository.select(request, Command.RENDER).release()

        expect:
        release.members().keySet().toList() == ['records-api']

        when:
        release.protectOutput(release.output(request, null))

        then:
        def problem = thrown(CheckoutProblem)
        problem.message.contains('protected checkout path')
        Files.readString(root.resolve(authored)) == 'invalid: [unopened excluded Model'
    }

    def 'CLI checks release, member and Operations command boundaries before transfer or output'() {
        expect:
        def result = cli(*args)
        result.code != 0
        result.err.contains(message)
        result.out.empty
        Files.notExists(root.resolve('.schelm'))

        where:
        args                                                          | message
        ['resolve', '--release', 'unknown']                            | 'Unknown release'
        ['resolve', '--deployment', 'records-api']                    | 'resolve --release records'
        ['resolve', RELEASE]                                          | 'resolve --release records'
        ['resolve', '--operations', 'platform', '--release', 'records'] | 'Invalid invocation configuration'
        ['resolve', '--deployment', 'records-api', '--release', 'records'] | 'Invalid invocation configuration'
        ['resolve', RELEASE, '--release', 'records']                   | 'Invalid invocation configuration'
        ['schemas', '--release', 'records']                            | 'needs a registered deployment'
        ['ops', 'inspect', '--release', 'records']                     | 'needs a registered deployment'
        ['ops', 'validate', '--release', 'records']                    | 'Select a member with --deployment'
        ['ops', 'template', '--release', 'records']                    | 'Select a member with --deployment'
        ['ops', 'schemas', '--release', 'records']                     | 'Select a member with --deployment'
        ['ops', 'ide', '--release', 'records', '--editor', 'vscode']    | 'Select a member with --deployment'
        ['render']                                                   | 'render --release records'
        ['render', '--operations', 'platform']                       | 'needs a registered deployment'
        ['render', RELEASE, '--release', 'records']                   | 'Invalid invocation configuration'
        ['render', RELEASE]                                          | 'render --release records'
        ['render', 'releases/']                                      | 'render --release records'
        ['render', '--release', 'records']                           | 'Missing local Package selection'
        ['render', '--deployment', 'records-sync', '--output', '-']   | 'render --release records'
        ['render', SYNC, '--output', 'publish']                       | 'render --release records'
        ['schemas', '--deployment', 'records-sync']                   | 'Missing local Package selection'
        ['ops', 'inspect', '--deployment', 'records-sync']            | 'Missing local Package selection'
    }

    def 'sole grouped deployment remains a member and a sole Operations context still falls back'() {
        given:
        def config = repo()
        config.remove('defaultDeployment')
        config.deployments = ['records-api': deployment(API, 'platform')]
        config.releases.records.members = ['records-api']
        file('schelm-repo.yaml', config)
        writeRelease(['records-api': releasePackage('api')])

        expect:
        cli('resolve').err.contains('resolve --release records')
        cli('render').err.contains('render --release records')
        select(Command.SCHEMAS).selected().descriptor() == root.resolve(API)

        when:
        file('schelm-repo.yaml', config + [deployments: [:], releases: [:]])

        then:
        select(Command.RESOLVE).selected().context().id() == 'platform'
        select(Command.RESOLVE).selected().registration() == null
    }

    def 'release directory ambiguity and hard-linked catalog inputs fail'() {
        given:
        file('schelm-repo.yaml', repo() + [releases: [records: [selection: 'workloads/api/records.yaml',
                members: ['records-api', 'records-sync']]]])
        Files.copy(root.resolve(RELEASE), root.resolve('workloads/api/records.yaml'))

        expect:
        cli('resolve', 'workloads/api').err.contains('Ambiguous target path')
        cli('resolve', 'workloads/api/records.yaml').err.contains('resolve --release records')

        when:
        Files.delete(root.resolve(RELEASE))
        Files.createLink(root.resolve(RELEASE), root.resolve(API))
        file('schelm-repo.yaml', repo())

        then:
        cli('resolve', '--release', 'records').err.contains('select the same file')
    }

    def 'a positional release file gives selector guidance even when the file is absent'() {
        given:
        Files.delete(root.resolve(RELEASE))

        expect:
        cli('resolve', RELEASE).err.contains('resolve --release records')
        cli('resolve', '--release', 'records').err.contains('file is missing')
        select(Command.INTRINSIC_OPERATIONS).selected().context().id() == 'platform'
    }

    def 'the catalog rejects a selection file routed through a symbolic link'() {
        given:
        def sibling = root.resolve('selection.yaml')
        Files.move(root.resolve(RELEASE), sibling)
        Files.createSymbolicLink(root.resolve(RELEASE), sibling)

        expect:
        cli('resolve', '--release', 'records').err.contains('own checkout location')
    }

    def 'publication protects release declarations, local ZIPs, other locks and neighboring Model inputs'() {
        given:
        writeRelease(['records-api': [id: 'records-api', location: 'packages/api.zip'],
                      'records-sync': [id: 'records-sync', location: root.resolve('packages/sync.zip').toUri().toString()]])
        def ops = select(Command.INTRINSIC_OPERATIONS, operations: 'platform').selected()
        def lock = ops.ownedLock()
        def paths = ops.protectedPaths(lock, CheckoutSelection.Publication.LOCK)

        expect:
        paths.containsAll(['releases/records.yaml', 'packages/api.zip', 'packages/sync.zip',
                           'locks/test/releases/records.lock', 'workloads/sync/application.yaml'].collect(root::resolve))
        !paths.contains(lock)

        when:
        def directory = root.resolve('releases')
        ops.protectPublication(directory, ops.protectedPaths(directory, CheckoutSelection.Publication.OPERATIONS_SCHEMAS))

        then:
        thrown(IllegalArgumentException)
    }

    @Issue('https://github.com/schelm-io/schelm/issues/149')
    def 'a release rejects output overrides before cache replay: #override'() {
        expect:
        def result = cli('render', '--release', 'records', '--output', override)
        result.code == 3
        result.err.contains('directory-only')
        result.err.contains('published/releases/records/test')
        result.out.empty
        Files.notExists(root.resolve('.schelm'))
        Files.notExists(root.resolve('published'))

        where:
        override << ['', ' ', '-', 'elsewhere', 'published/releases/records/prod', 'published/releases/Records/test']
    }

    def 'an explicit release output uses the caller working directory and checkout root spelling'() {
        given:
        Path alias = root.resolve('checkout-alias')
        Files.createSymbolicLink(alias, root)
        def request = new GitOpsTarget(alias.resolve('workloads'), alias.toString(), null, null, null, 'records', 'test')
        def release = CheckoutRepository.select(request, Command.RENDER).release()

        expect:
        release.output(request, '../published/releases/records/test') == root.resolve('published/releases/records/test')
    }

    def 'the release footprint rejects a dangling alias before replay'() {
        given:
        Files.createSymbolicLink(root.resolve('published'), Path.of('nowhere'))

        expect:
        def result = cli('render', '--release', 'records')
        result.code == 3
        result.err.contains('without symbolic links')
        Files.exists(root.resolve('published'), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        Files.notExists(root.resolve('.schelm'))
    }

    def 'the managed release namespace and independent publication protect each other'() {
        given:
        member('records-preview', PREVIEW, [applicationPackage: independentPackage(),
                                           render: [output: 'published/releases/records']])
        def request = new GitOpsTarget(root, null, null, null, null, 'records', 'test')
        def release = CheckoutRepository.select(request, Command.RENDER).release()

        when:
        release.protectOutput(release.output(request, null))

        then:
        thrown(CheckoutProblem)

        when:
        def independent = cli('render', '--deployment', 'records-preview')

        then:
        independent.code == 3
        independent.err.contains('protected checkout path')
        Files.notExists(root.resolve('published'))
    }

    def 'bounded release diagnostics retain both sides of a conflict with many artifacts'() {
        given:
        def release = select(Command.RENDER, release: 'records').release()
        def sources = (1..9).collect { new ReleaseArtifacts.Source('records-api', "artifact-${it}.yaml") }
        sources << new ReleaseArtifacts.Source('records-sync', 'application.yaml')
        def locations = sources.withIndex().collect { source, index ->
            new ArtifactChecks.Location(index, "${source.deploymentKey()}/${source.memberPath()}", null, [])
        }
        def finding = new ArtifactChecks.Finding(ArtifactChecks.Status.VIOLATION, 'RELEASE_ROOT_CONFLICT',
                'SECRET_UNPROJECTED_FINDING', locations, null)
        def failure = new ReleaseRenderFailure(release, null, sources,
                new ArtifactChecks.CheckFailure(new ArtifactChecks.Report([finding])))
        def text = new StringWriter()

        expect:
        FailureDiagnostic.report(failure, new PrintWriter(text), false) == 10
        text.toString().contains("member='records-api'")
        text.toString().contains("member='records-sync'")
        text.toString().readLines().count { it.startsWith('schelm: member=') } == 8
        !text.toString().contains('SECRET_UNPROJECTED_FINDING')
    }

    def 'ordinary duplicate diagnostics expose bounded escaped target facts only'() {
        given:
        def release = select(Command.RENDER, release: 'records').release()
        def authorities = new KubernetesDuplicateCheck.Inputs(
                [(new KubernetesDuplicateCheck.GroupKind('test.example', 'Record')): KubernetesDuplicateCheck.Scope.NAMESPACED],
                'fallback')
        String identity = 'row\\n' + 'x' * 260 + 'OMITTED_LONG_TAIL'
        String document = """\
            apiVersion: test.example/v1
            kind: Record
            metadata:
              name: "${identity}"
              annotations: {unrelated: SECRET_RENDERED_CONTENT}
        """.stripIndent()
        def group = new ReleaseArtifacts()
        group.add('records-api', new ArtifactSnapshot([
                new Artifact('one.yaml', 'application/yaml', document, [])], []), [authorities])
        group.add('records-sync', new ArtifactSnapshot([
                new Artifact('two.yaml', 'application/yaml', document.replace('v1', 'v2'), [])], []), [authorities])

        when:
        group.finish()

        then:
        def cause = thrown(ArtifactChecks.CheckFailure)
        def failure = new ReleaseRenderFailure(release, null, group.sources(), group.targetDiagnostics(), cause)
        def text = new StringWriter()
        FailureDiagnostic.report(failure, new PrintWriter(text), false) == 10
        String ordinary = text.toString()
        ordinary.contains("group='test.example'; kind='Record'; effective namespace='fallback'; name='row" + '\\u000a')
        ordinary.contains("artifact='records-api/one.yaml'; member path='one.yaml'; document=1")
        ordinary.contains("artifact='records-sync/two.yaml'; member path='two.yaml'; document=1")
        !ordinary.contains('test.example/v1')
        !ordinary.contains('test.example/v2')
        !ordinary.contains('OMITTED_LONG_TAIL')
        !ordinary.contains('SECRET_RENDERED_CONTENT')
    }

    def 'release publication protects #kind at its reserved footprint: #path'() {
        given:
        def request = new GitOpsTarget(root, null, null, null, null, 'records', 'test')
        switch (kind) {
            case 'Model' -> member('records-api', API, [models: [application: path]])
            case 'Operations pin' -> file('schelm-repo.yaml', repo() + [lockDirectory: path])
            case 'local ZIP' -> writeRelease(['records-api': [id: 'records-api', location: path], 'records-sync': releasePackage('sync')])
            case 'nested Git' -> Files.createDirectories(root.resolve(path))
        }
        def release = CheckoutRepository.select(request, Command.RENDER).release()

        when:
        release.protectOutput(release.output(request, null))

        then:
        def problem = thrown(CheckoutProblem)
        problem.message.contains(message)

        where:
        kind            | path                                                       | message
        'Model'         | 'published/releases/records/.test.schelm-staging/app.yaml'  | 'protected checkout path'
        'Operations pin'  | 'published/releases/records/.test.schelm-backup'            | 'protected checkout path'
        'local ZIP'     | 'published/releases/records/test/app.zip'                  | 'protected checkout path'
        'nested Git'    | 'published/releases/records/test/nested/.git'              | 'replace a Git checkout'
    }

    def 'a local Package cannot alias a different member Model or registered defaults'() {
        given:
        file('workloads/sync/application.yaml', [serviceName: 'records-sync'])
        file('shared/defaults.yaml', [logFormat: 'json'])
        file('schelm-repo.yaml', repo() + [scopes: [shared: [defaults: 'shared/defaults.yaml']]])
        Files.createDirectory(root.resolve('artifacts'))
        Files.createLink(root.resolve('artifacts/api.zip'), root.resolve(input))
        writeRelease(['records-api': [id: 'records-api', location: root.resolve('artifacts/api.zip').toUri().toString()],
                      'records-sync': releasePackage('sync')])

        expect:
        def result = cli('resolve', '--release', 'records')
        result.err.contains('overlaps a protected checkout path') || result.err.contains('select the same file')
        result.err.contains(input)
        Files.notExists(root.resolve('.schelm'))

        where:
        input << ['workloads/sync/application.yaml', 'shared/defaults.yaml']
    }

    def 'intrinsic lock protection uses local paths even when a neighboring release is incomplete'() {
        given:
        writeRelease(['records-api': [id: 'records-api', location: 'artifacts/api.zip']])
        Files.delete(root.resolve(SYNC))
        def selected = select(Command.INTRINSIC_OPERATIONS, deployment: 'records-api').selected()

        expect:
        selected.context().id() == 'platform'
        cli('resolve', '--release', 'records').err.contains('missing [records-sync]')

        when:
        member('records-sync', SYNC)
        def ops = select(Command.RESOLVE, operations: 'platform').selected()

        then:
        ops.protectedPaths(ops.ownedLock(), CheckoutSelection.Publication.LOCK).contains(root.resolve('artifacts/api.zip'))
    }

    def 'intrinsic member selection retains its grant with a missing sibling descriptor'() {
        given:
        file('schelm-repo.yaml', repo() + [applicationOperations: [platform: ['records-api': [test: [
                sourceRoot: 'workloads/api/requests', additions: true
        ]]]]])
        member('records-api', API, [operationsChanges: [test: [fragments: [
                [key: 'pg', path: 'workloads/api/requests/pg.yaml']
        ]]]])
        project(OPS, ['test', 'prod'], [routes: [[fileName: 'pg.yaml', root: 'postgres']]])
        Files.delete(root.resolve(SYNC))

        expect:
        def result = select(Command.INTRINSIC_OPERATIONS, deployment: 'records-api').selected()
        result.applicationOperations().fragments().size() == 1
        select(Command.INTRINSIC_OPERATIONS, operations: 'platform').selected().applicationOperations().fragments().empty

        when:
        file('schelm-repo.yaml', repo())

        then:
        cli('ops', 'validate', '--deployment', 'records-api').err.contains('addition of pg denied')
    }

    private CheckoutRepository.Target select(Map args = [:], Command command) {
        CheckoutRepository.select(new GitOpsTarget(root, null, args.target, args.deployment, args.operations,
                args.release, args.stage), command)
    }

    private Map cli(String... args) {
        def out = new ByteArrayOutputStream()
        def err = new ByteArrayOutputStream()
        def invocation = args.collect { it.indexOf('/') >= 0 ? root.resolve(it).toString() : it }
        def code = SchelmCli.run((invocation + ['--checkout', root.toString()]) as String[],
                new PrintStream(out), new PrintStream(err), [:])
        [code: code, out: out.toString('UTF-8'), err: err.toString('UTF-8')]
    }

    private void writeCheckout(Map config = repo()) {
        file('schelm-repo.yaml', config)
        member('records-api', API)
        member('records-sync', SYNC)
        member('records-preview', PREVIEW, [applicationPackage: independentPackage(),
                                           render: [defaultNamespace: 'records-preview', output: 'published/records-preview']])
        writeRelease()
        project(OPS, ['test', 'prod'])
    }

    private static Map repo() {
        [stages: [test: [production: false], prod: [production: true]], activeStage: 'test',
         defaultDeployment: 'records-api', deployments: [
                'records-api': deployment(API, 'platform'),
                'records-sync': deployment(SYNC, 'platform'),
                'records-preview': deployment(PREVIEW, 'platform')
         ], operationsProjects: [platform: [project: OPS, profile: 'default']],
         releases: [records: [selection: RELEASE, members: ['records-api', 'records-sync']]]]
    }

    private static Map deployment(String descriptor, String context) {
        [descriptor: descriptor, operationsContext: context]
    }

    private void member(String id, String path, Map changes = [:]) {
        def modelPath = Path.of(path).resolveSibling('application.yaml').toString()
        file(path, [deploymentId: id, models: [application: modelPath], render: [defaultNamespace: 'records']] + changes)
    }

    private static Map independentPackage() {
        [id: 'records-api', version: '2.7.3', location: 'artifacts/api-2.7.3.zip']
    }

    private void writeRelease(Map members = ['records-api': releasePackage('api'), 'records-sync': releasePackage('sync')]) {
        file(RELEASE, [version: '2.7.4', repository: 'https://packages.example.invalid/releases/', members: members])
    }

    private static Map releasePackage(String member) {
        [id: "records-$member".toString(), module: "example.records:$member".toString()]
    }

    private void project(String path, List<String> stages, Map extra = [:]) {
        file(path, [profiles: [default: [package: [id: 'records-platform', version: '1.6.0',
                location: 'https://packages.example.invalid/operator/records-platform-1.6.0.zip']]],
                    stages: stages.collectEntries { [(it): [environment: Path.of(path).resolveSibling("${it}.yaml").toString()]] }] + extra)
    }

    private void file(String target, Object contents) {
        def path = root.resolve(target)
        Files.createDirectories(path.parent)
        Files.writeString(path, contents instanceof String ? contents : ManifestYaml.dump(contents))
    }
}
