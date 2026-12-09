// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import groovy.transform.CompileStatic
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.MultipleCompilationErrorsException
import org.codehaus.groovy.control.customizers.ASTTransformationCustomizer
import spock.lang.Specification

/** A typed value of the kind a Script receives; the consumer below is compiled with @CompileStatic. */
class SampleView {
    String name
    List<String> ids
    String lower() { name.toLowerCase() }
}

class TreeBuilderStaticSpec extends Specification {
    private static final String HEADER = '''
        import io.schelm.targets.TreeBuilder
        import io.schelm.renderer.SampleView
        SampleView view = new SampleView(name: 'Sample', ids: ['one', 'two'])
    '''

    private Object run(String body) {
        def config = new CompilerConfiguration()
        config.addCompilationCustomizers(new ASTTransformationCustomizer(CompileStatic))
        new GroovyShell(getClass().classLoader, config).evaluate(HEADER + body)
    }

    def 'a statically compiled consumer builds nested blocks from typed values'() {
        when:
        Map tree = (Map) run('''
            TreeBuilder.build {
                put 'kind', 'ExternalSecret'
                nest('metadata') {
                    put 'name', view.lower()
                    nest('annotations') { put 'argocd.argoproj.io/sync-wave', '-1' }
                }
                nest('spec') {
                    put 'data', view.ids.collect { String id -> TreeBuilder.build { put 'secretKey', id; putPath 'remoteRef.key', "${view.name}/${id}" } }
                }
            }
        ''')

        then:
        tree == [kind: 'ExternalSecret',
                 metadata: [name: 'sample', annotations: ['argocd.argoproj.io/sync-wave': '-1']],
                 spec: [data: [[secretKey: 'one', remoteRef: [key: 'Sample/one']], [secretKey: 'two', remoteRef: [key: 'Sample/two']]]]]
    }

    def 'a misspelled builder method is rejected at compile time, also inside a nested block'() {
        when:
        run("TreeBuilder.build { nest('metadata') { putt 'name', view.name } }")

        then:
        MultipleCompilationErrorsException e = thrown()
        e.message.contains('putt')
    }

    def 'an invalid call on a typed value is rejected at compile time'() {
        when:
        run("TreeBuilder.build { put 'name', view.nme(); }")

        then:
        MultipleCompilationErrorsException e = thrown()
        e.message.contains('nme')
    }
}
