// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation

import spock.lang.Specification

class ToolScopeSpec extends Specification {
    def 'the invocation Struct creates concrete command children with their owner'() {
        given:
        def invocation = Invocation.Create.FromStruct([
                tool: [:],
                resolve: [checkout: 'work'],
                render: [checkout: 'work', stage: 'dev']
        ])

        expect:
        invocation.resolve instanceof ResolveInvocation
        invocation.render instanceof RenderInvocation
        invocation.render.stage == 'dev'
        invocation.resolve.invocation.is(invocation)
        invocation.render.invocation.is(invocation)
    }

    def 'omitted diagnostic inputs use the field initializers'() {
        when:
        def tool = ToolScope.Create.FromStruct([:])

        then:
        tool.level == DiagnosticLevel.INFO
        !tool.stacktrace
        !tool.showStacktraces()
    }

    def 'effective stacktraces combine the authored flag and level'() {
        when:
        def tool = ToolScope.Create.FromStruct([level: level, stacktrace: requested])

        then:
        tool.stacktrace == requested
        tool.showStacktraces() == effective

        where:
        level   | requested || effective
        'debug' | false     || true
        'trace' | false     || true
        'info'  | true      || true
        'error' | true      || true
        'error' | false     || false
    }
}
