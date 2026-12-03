// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan

import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Unroll

import java.nio.file.Files
import java.nio.file.Path

import static io.schelm.renderplan.RenderPlanException.Phase.*

class RenderPlannerSpec extends Specification {
    @TempDir Path temporary
    List<String> events = []

    InputRoot root(String id) {
        new InputRoot(id, Files.createDirectories(temporary.resolve(id)))
    }

    Path write(InputRoot root, String name, String value = name) {
        Path file = root.directory().resolve(name)
        Files.createDirectories(file.parent)
        Files.writeString(file, value)
    }

    RendererCatalog.Registration renderer(String id, List<String> suffixes, Closure behavior = null) {
        new RendererCatalog.Registration(id, suffixes, { InputSnapshot input, PreparationContext context ->
            events << "prepare:${id}:${input.source().relativePath()}"
            if (behavior != null) return behavior(input, context)
            new FixtureUnit(new String(input.bytes(), 'UTF-8'), events)
        } as FileRenderer)
    }

    RenderPlanner planner(RendererCatalog.Registration... registrations) {
        new RenderPlanner(new RendererCatalog(registrations.toList()))
    }

    static class FixtureUnit implements FileRenderer.PreparedUnit {
        final String captured
        final List<String> events
        FixtureUnit(String captured, List<String> events) { this.captured = captured; this.events = events }
        String execute() { events << 'execute'; captured }
    }

    def 'filename dispatch precedes preparation and roots are additive in stable relative path order'() {
        given:
        def first = root('package')
        def second = root('checkout')
        ['z/b.render', 'A.render', 'a.text', 'helpers/Names.groovy', 'projections/View.groovy', 'assets/logo.svg', 'ignored.RENDER'].each { write(first, it) }
        write(second, 'A.render', 'different source, same relative name')
        def runner = planner(renderer('script', ['.render']), renderer('text', ['.text', '.txt.fixture']))

        when:
        def plan = runner.discover([first, second])

        then:
        events.empty
        plan.entries()*.source()*.relativePath() == ['A.render', 'a.text', 'z/b.render', 'A.render']
        plan.entries()*.source()*.root()*.id() == ['package', 'package', 'package', 'checkout']
        plan.entries()*.rendererId() == ['script', 'text', 'script', 'script']
        plan.entries()[0].source().uri() != plan.entries()[3].source().uri()

        when:
        def prepared = plan.prepare()

        then:
        prepared.entries()*.rendererId() == ['script', 'text', 'script', 'script']
        events == ['prepare:script:A.render', 'prepare:text:a.text', 'prepare:script:z/b.render', 'prepare:script:A.render']
        runner.discover([first, second]).entries() == plan.entries()
    }

    def 'discovery and explicit selection produce equal identities and equivalent prepared units'() {
        given:
        def input = root('input')
        write(input, 'b.txt.fixture', 'text bytes')
        write(input, 'a.render', 'script bytes')
        def runner = planner(renderer('script', ['.render']), renderer('text', ['.text', '.txt.fixture']))
        def discovered = runner.discover([input])

        when:
        def explicit = runner.plan([new SourceSelection(input, './a.render', 'script'), new SourceSelection(input, 'b.txt.fixture')])
        def a = discovered.prepare()
        def b = explicit.prepare()

        then:
        explicit.entries() == discovered.entries()
        a.entries()*.input()*.sha256() == b.entries()*.input()*.sha256()
        a.entries()*.unit()*.captured == ['script bytes', 'text bytes']
        a.entries()*.unit()*.captured == b.entries()*.unit()*.captured
        !events.contains('execute')
    }

    def 'explicit ordering is retained instead of being sorted like discovery'() {
        given:
        def input = root('input')
        write(input, 'a.render'); write(input, 'b.render')

        expect:
        planner(renderer('script', ['.render'])).plan([
            new SourceSelection(input, 'b.render'), new SourceSelection(input, 'a.render')
        ]).prepare().entries()*.input()*.source()*.relativePath() == ['b.render', 'a.render']
    }

    @Unroll
    def 'ambiguous matching rejects #mode before either parser is invoked even with an explicit renderer'() {
        given:
        def input = root('input')
        write(input, 'a.render')
        def runner = planner(renderer('wide', ['render']), renderer('narrow', ['.render']))

        when:
        if (mode == 'discovery') runner.discover([input])
        else runner.plan([new SourceSelection(input, 'a.render', mode == 'named' ? 'wide' : null)])

        then:
        def failure = thrown(RenderPlanException)
        failure.phase() == PLANNING
        ['ambiguous', 'wide', 'narrow', 'input', 'a.render'].every { failure.message.contains(it) }
        events.empty

        where:
        mode << ['discovery', 'inferred', 'named']
    }

    @Unroll
    def 'invalid explicit selection #name with #requested fails clearly before preparation'() {
        given:
        def input = root('input')
        write(input, 'a.render'); write(input, 'helper.groovy')
        def runner = planner(renderer('script', ['.render']), renderer('text', ['.text']))

        when:
        runner.plan([new SourceSelection(input, name, requested)])

        then:
        def failure = thrown(RenderPlanException)
        failure.phase() == PLANNING
        failureChain(failure).any { it.message?.contains(diagnostic) }
        failure.message.contains(name)
        failure.message.contains('input')
        if (requested != null) assert failure.message.contains(requested)
        events.empty

        where:
        name            | requested | diagnostic
        'a.render'      | 'unknown' | 'unknown renderer'
        'helper.groovy' | 'script'  | 'unsupported entry'
        'helper.groovy' | null      | 'unsupported entry'
        'a.render'      | 'text'    | 'does not support'
        '../a.render'   | 'script'  | 'within the input root'
        'absent.render' | 'script'  | 'absent.render'
    }

    def 'duplicate explicit selection includes normalized aliases and both renderer origins'() {
        given:
        def input = root('input')
        write(input, 'a.render')

        when:
        planner(renderer('script', ['.render'])).plan([
            new SourceSelection(input, 'a.render'), new SourceSelection(input, 'sub/../a.render')
        ])

        then:
        def failure = thrown(RenderPlanException)
        failure.phase() == PLANNING
        failure.message.contains('Duplicate source selection')
        failure.message.count("renderer 'script'") == 2
        failure.message.count("source 'a.render'") == 2
        events.empty
    }

    def 'overlapping roots reject the same physical file with both root and relative identities'() {
        given:
        def outer = root('outer')
        write(outer, 'nested/a.render')
        def inner = new InputRoot('inner', outer.directory().resolve('nested'))

        when:
        planner(renderer('script', ['.render'])).discover([outer, inner])

        then:
        def failure = thrown(RenderPlanException)
        ['Duplicate', 'outer', 'inner', 'nested/a.render', "source 'a.render'"].every { failure.message.contains(it) }
        events.empty
    }

    def 'file symlinks and hardlinks cannot duplicate an entry and directory symlinks are not traversed'() {
        given:
        def input = root('input')
        def original = write(input, 'a.render')
        Files.createSymbolicLink(input.directory().resolve('alias.render'), original)

        when:
        def runner = planner(renderer('script', ['.render']))
        runner.discover([input])

        then:
        thrown(RenderPlanException)

        when:
        Files.delete(input.directory().resolve('alias.render'))
        Files.createLink(input.directory().resolve('hard.render'), original)
        runner.discover([input])

        then:
        thrown(RenderPlanException)

        when:
        Files.delete(input.directory().resolve('hard.render'))
        Files.createSymbolicLink(input.directory().resolve('loop'), input.directory())

        then:
        runner.discover([input]).entries()*.source()*.relativePath() == ['a.render']

        cleanup:
        Files.deleteIfExists(input.directory().resolve('loop'))
    }

    def 'selected file symlink escaping root is rejected with renderer and origin'() {
        given:
        def input = root('input')
        Files.createSymbolicLink(input.directory().resolve('alias.render'), Files.writeString(temporary.resolve('outside'), 'outside'))

        when:
        planner(renderer('script', ['.render'])).discover([input])

        then:
        def failure = thrown(RenderPlanException)
        ['script', 'input', 'alias.render'].every { failure.message.contains(it) }
        failure.cause.message.contains('escapes')
    }

    def 'empty roots empty explicit plans and helper-only roots prepare to empty plans'() {
        given:
        def input = root('input')
        write(input, 'helper.groovy')
        def runner = planner(renderer('script', ['.render']))

        expect:
        runner.discover([]).prepare().entries().empty
        runner.plan([]).prepare().entries().empty
        runner.discover([input]).prepare().entries().empty
        new RenderPlanner(new RendererCatalog([])).discover([input]).entries().empty
        events.empty
    }

    def 'catalog identity collisions and invalid root identities fail before preparation'() {
        when:
        planner(renderer('same', ['.one']), renderer('same', ['.two']))

        then:
        def failure = thrown(RenderPlanException)
        failure.phase() == CATALOG
        failure.message.contains("Duplicate renderer id 'same'")

        when:
        def one = root('one')
        def two = root('two')
        planner(renderer('script', ['.render'])).discover([new InputRoot('shared', one.directory()), new InputRoot('shared', two.directory())])

        then:
        def conflict = thrown(RenderPlanException)
        ['shared', 'one', 'two'].every { conflict.message.contains(it) }

        when:
        planner().discover([new InputRoot('missing', temporary.resolve('absent'))])

        then:
        def missing = thrown(RenderPlanException)
        missing.phase() == PLANNING
        missing.message.contains('missing')
        missing.cause instanceof IOException
    }

    def 'entries are captured at preparation start and renderer mutation cannot change later entry bytes'() {
        given:
        def input = root('input')
        write(input, 'a.render', 'old a'); write(input, 'b.render', 'old b')
        def runner = planner(renderer('script', ['.render']) { entry, context ->
            if (entry.source().relativePath() == 'a.render') write(input, 'b.render', 'edited by preparation')
            new FixtureUnit(new String(entry.bytes(), 'UTF-8'), events)
        })
        def plan = runner.discover([input])
        write(input, 'a.render', 'new a before prepare')

        when:
        def prepared = plan.prepare()
        write(input, 'a.render', 'after prepare'); Files.delete(input.directory().resolve('b.render'))

        then:
        prepared.entries()*.unit()*.captured == ['new a before prepare', 'old b']
        prepared.entries()*.input().collect { new String(it.bytes(), 'UTF-8') } == ['new a before prepare', 'old b']
        prepared.entries()[1].input().sha256() == '91b6a472439e5d3e1bbc69be3c736b08ad00ed8c04e04a73ec8b38b2ccc5b94d'
    }

    def 'renderer declared transitive dependencies retain edits before preparation and freeze later edits'() {
        given:
        def input = root('input')
        write(input, 'a.render')
        write(input, 'helpers/list.txt', 'assets/notice.txt')
        write(input, 'assets/notice.txt', 'old')
        def runner = planner(renderer('script', ['.render']) { entry, context ->
            def helper = context.capture('helpers/list.txt')
            def asset = context.capture(new String(helper.bytes(), 'UTF-8'))
            assert context.capture('./assets/notice.txt').is(asset)
            new FixtureUnit(new String(asset.bytes(), 'UTF-8'), events)
        })
        def plan = runner.discover([input])
        write(input, 'assets/notice.txt', 'before prepare')

        when:
        def prepared = plan.prepare()
        write(input, 'helpers/list.txt', 'now missing')
        write(input, 'assets/notice.txt', 'after prepare')

        then:
        prepared.entries()[0].dependencies()*.source()*.relativePath() == ['helpers/list.txt', 'assets/notice.txt']
        prepared.entries()[0].dependencies().collect { new String(it.bytes(), 'UTF-8') } == ['assets/notice.txt', 'before prepare']
        prepared.entries()[0].unit().execute() == 'before prepare'

        when:
        plan.prepare()

        then:
        def failure = thrown(RenderPlanException)
        ['PREPARATION', 'script', 'input', 'a.render'].every { failure.message.contains(it) }
        failureChain(failure.cause).any { it.message?.contains('now missing') }
    }

    def 'shared dependency bytes are captured once per prepare and recaptured on the next invocation'() {
        given:
        def input = root('input')
        write(input, 'a.render'); write(input, 'b.render'); write(input, 'asset.txt', 'original')
        def runner = planner(renderer('script', ['.render']) { entry, context ->
            def dependency = context.capture('asset.txt')
            write(input, 'asset.txt', 'changed')
            new FixtureUnit(new String(dependency.bytes(), 'UTF-8'), events)
        })
        def plan = runner.discover([input])

        expect:
        plan.prepare().entries()*.unit()*.captured == ['original', 'original']
        plan.prepare().entries()*.unit()*.captured == ['changed', 'changed']
    }

    def 'selected entries reused as dependencies share precaptured bytes including symlink aliases'() {
        given:
        def input = root('input')
        write(input, 'a.render'); write(input, 'b.render', 'original')
        Files.createSymbolicLink(input.directory().resolve('asset.bin'), input.directory().resolve('b.render'))
        def plan = planner(renderer('script', ['.render']) { entry, context ->
            write(input, 'b.render', 'edited')
            def dependency = context.capture('asset.bin')
            new FixtureUnit(new String(dependency.bytes(), 'UTF-8'), events)
        }).discover([input])

        expect:
        plan.prepare().entries()*.unit()*.captured == ['original', 'original']
    }

    def 'hardlink dependency paths follow the documented separate canonical URI capture policy'() {
        given:
        def input = root('input')
        write(input, 'a.render')
        def selected = write(input, 'b.render', 'original')
        Files.createLink(input.directory().resolve('asset.bin'), selected)
        def plan = planner(renderer('script', ['.render']) { entry, context ->
            write(input, 'b.render', 'edited')
            new FixtureUnit(new String(context.capture('asset.bin').bytes(), 'UTF-8'), events)
        }).discover([input])

        when:
        def prepared = plan.prepare()

        then:
        new String(prepared.entries()[1].input().bytes(), 'UTF-8') == 'original'
        prepared.entries()*.unit()*.captured == ['edited', 'edited']
    }

    def 'dependency path escape fails preparation with entry renderer and dependency context'() {
        given:
        def input = root('input')
        write(input, 'a.render')
        def plan = planner(renderer('script', ['.render']) { entry, context ->
            context.capture('../outside')
            new FixtureUnit('unreachable', events)
        }).discover([input])

        when:
        plan.prepare()

        then:
        def failure = thrown(RenderPlanException)
        ['PREPARATION', 'script', 'input', 'a.render'].every { failure.message.contains(it) }
        failureChain(failure.cause).any { it.message?.contains('../outside') }
        failureChain(failure.cause).any { it.message?.contains('within the input root') }
        events == ['prepare:script:a.render']
    }

    def 'retargeting a selected file symlink changes identity and fails before preparation'() {
        given:
        def input = root('input')
        def first = write(input, 'first.bin')
        def second = write(input, 'second.bin')
        def alias = Files.createSymbolicLink(input.directory().resolve('alias.render'), first)
        def plan = planner(renderer('script', ['.render'])).discover([input])
        Files.delete(alias)
        Files.createSymbolicLink(alias, second)

        when:
        plan.prepare()

        then:
        def failure = thrown(RenderPlanException)
        ['PREPARATION', 'script', 'alias.render'].every { failure.message.contains(it) }
        failure.cause.message.contains('identity changed')
        events.empty
    }

    def 'missing later entry fails capture before any renderer prepares'() {
        given:
        def input = root('input')
        write(input, 'a.render'); write(input, 'b.render')
        def plan = planner(renderer('script', ['.render'])).discover([input])
        Files.delete(input.directory().resolve('b.render'))

        when:
        plan.prepare()

        then:
        def failure = thrown(RenderPlanException)
        ['PREPARATION', 'script', 'input', 'b.render'].every { failure.message.contains(it) }
        events.empty
    }

    @Unroll
    def 'later preparation failure #kind returns no plan retains cause and never executes units'() {
        given:
        def input = root('input')
        write(input, 'a.render'); write(input, 'b.render')
        def original = new IllegalArgumentException('fixture parser rejects bad syntax')
        PreparationContext savedContext
        def runner = planner(renderer('script', ['.render']) { entry, context ->
            savedContext = context
            if (entry.source().relativePath() == 'b.render') {
                if (kind == 'parser') throw original
                if (kind == 'missing dependency') context.capture('missing.asset')
                if (kind == 'null unit') return null
            }
            new FixtureUnit('prepared', events)
        })
        PreparedPlan result = null

        when:
        result = runner.discover([input]).prepare()

        then:
        def failure = thrown(RenderPlanException)
        failure.phase() == PREPARATION
        ['script', 'input', 'b.render'].every { failure.message.contains(it) }
        if (kind == 'parser') assert failure.cause.is(original)
        if (kind == 'missing dependency') assert failure.cause.message.contains('missing.asset')
        result == null
        events == ['prepare:script:a.render', 'prepare:script:b.render']

        when:
        savedContext.capture('a.render')

        then:
        thrown(RenderPlanException)

        where:
        kind << ['parser', 'missing dependency', 'null unit']
    }

    def 'input bytes and lists are defensive and dependency capture closes after successful preparation'() {
        given:
        def input = root('input')
        write(input, 'a.render', 'abc'); write(input, 'asset.txt', 'abc')
        PreparationContext retained
        def plan = planner(renderer('script', ['.render']) { entry, context ->
            retained = context
            context.capture('asset.txt')
            entry.bytes()[0] = 0
            new FixtureUnit(new String(entry.bytes(), 'UTF-8'), events)
        }).discover([input])
        def prepared = plan.prepare()

        expect:
        prepared.entries()[0].input().sha256() == 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad'
        prepared.entries()[0].unit().captured == 'abc'
        prepared.entries()[0].dependencies()[0].sha256() == prepared.entries()[0].input().sha256()

        when:
        plan.entries().clear()
        then:
        thrown(UnsupportedOperationException)

        when:
        prepared.entries().clear()
        then:
        thrown(UnsupportedOperationException)

        when:
        prepared.entries()[0].dependencies().clear()
        then:
        thrown(UnsupportedOperationException)

        when:
        retained.capture('asset.txt')
        then:
        thrown(RenderPlanException)
    }
    private static List<Throwable> failureChain(Throwable failure) {
        def failures = []
        for (Throwable current = failure; current != null && failures.size() < 12; current = current.cause) failures << current
        failures
    }

}
