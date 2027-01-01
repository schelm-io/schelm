// SPDX-License-Identifier: Apache-2.0
import groovy.json.JsonOutput
import groovy.util.DelegatingScript
import org.codehaus.groovy.control.CompilerConfiguration

File output = new File(args[0])
def schemaConfig = new CompilerConfiguration()
schemaConfig.parameters = true
schemaConfig.optimizationOptions.groovydoc = true
schemaConfig.targetDirectory = new File(output, 'classes')
def loader = new GroovyClassLoader(this.class.classLoader, schemaConfig)
loader.parseClass('''
package bindingprobe
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Optional
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
@DSL class SourceApp { String name }
@DSL class Child { String value }
@DSL class Target {
    String value
    @Optional Child child
}
@DSL class CollisionTarget extends Target {
    @Optional @Field(FieldType.LINK) SourceApp application
}
''', 'ProbeSchemas.groovy')
Class sourceType = loader.loadClass('bindingprobe.SourceApp')
Class targetType = loader.loadClass('bindingprobe.Target')
Class collisionTargetType = loader.loadClass('bindingprobe.CollisionTarget')
def application = sourceType.Create.With(name: 'binding-source')
def delegateApplication = sourceType.Create.With(name: 'delegate-source')
List results = []
String imports = 'import bindingprobe.*\n'

def record = { String name, String code, boolean delegating, boolean collision,
               String expectedValue, String expectedFailure, boolean nullCollision = false ->
    File source = new File(output, name + '.groovy')
    source.text = imports + code + '\n'
    def config = new CompilerConfiguration()
    config.parameters = true
    if (delegating) config.scriptBaseClass = DelegatingScript.name
    def shell = new GroovyShell(loader, new Binding(application: application), config)
    Map result = [name: name, delegating: delegating, collision: collision]
    try {
        def script = shell.parse(source)
        def target
        if (delegating) {
            Map context = collision ? [application: delegateApplication] : [:]
            Class actualTarget = collision || nullCollision ? collisionTargetType : targetType
            target = actualTarget.Create.With(context) {
                script.setDelegate(delegate)
                script.run()
            }
        } else {
            target = script.run()
        }
        result.value = target.value
        result.child = target.child?.value
        result.status = 'success'
        assert expectedFailure == null : "${name} unexpectedly succeeded"
        assert result.value == expectedValue : "${name}: ${result}"
        if (code.contains('child {')) assert result.child == expectedValue : "${name}: ${result}"
    } catch (Throwable failure) {
        List chain = []
        for (Throwable cause = failure; cause != null && !chain.any { it.is(cause) }; cause = cause.cause) chain.add(cause)
        result.status = 'failure'
        result.failureTypes = chain*.class*.name
        result.message = chain.last().message
        if (expectedFailure == null) throw failure
        assert chain.any { it.class.name.endsWith(expectedFailure) } : "${name}: ${result}"
    }
    results << result
    println "${name}: ${result.status}${result.value ? ' (' + result.value + ')' : ''}"
}

String nested = '''
assert resolveStrategy == Closure.DELEGATE_ONLY
value app.name
child {
    assert resolveStrategy == Closure.DELEGATE_ONLY
    value app.name
}
'''
record('plain-local', 'SourceApp app = application\nTarget.Create.With {\n' + nested + '\n}', false, false, 'binding-source', null)
record('plain-binding-direct', 'Target.Create.With { value application.name }', false, false, null, 'MissingPropertyException')
record('plain-binding-assignment', 'app = application\nTarget.Create.With { value app.name }', false, false, null, 'MissingPropertyException')
record('plain-map', 'def view = [name: application.name]\nTarget.Create.With { value view.name; child { value view.name } }', false, false, 'binding-source', null)
record('plain-class', 'class View { String name }\nView view = new View(name: application.name)\nTarget.Create.With { value view.name; child { value view.name } }', false, false, 'binding-source', null)
record('delegating-local', 'SourceApp app = application\nvalue app.name\nchild { assert resolveStrategy == Closure.DELEGATE_ONLY; value app.name }', true, false, 'binding-source', null)
record('delegating-binding-top', 'value application.name', true, false, 'binding-source', null)
record('delegating-binding-nested', 'value application.name\nchild { value application.name }', true, false, null, 'MissingPropertyException')
record('delegating-map', 'def view = [name: application.name]\nvalue view.name\nchild { value view.name }', true, false, 'binding-source', null)
record('delegating-class', 'class View { String name }\nView view = new View(name: application.name)\nvalue view.name\nchild { value view.name }', true, false, 'binding-source', null)
record('delegating-collision', 'SourceApp app = application\nvalue app.name\nchild { value app.name }', true, true, null, 'GroovyCastException')
record('delegating-collision-dynamic', 'def app = application\nvalue app.name\nchild { value app.name }', true, true, 'delegate-source', null)
record('delegating-explicit-binding', 'SourceApp app = (SourceApp) this.getBinding().getVariable("application")\nvalue app.name\nchild { value app.name }', true, true, 'binding-source', null)
record('plain-explicit-binding-inside', 'Target.Create.With { value this.getBinding().getVariable("application").name }', false, false, 'binding-source', null)
record('plain-target-property-null', 'CollisionTarget.Create.With { value application.name }', false, false, null, 'NullPointerException')
record('delegating-null-collision', 'SourceApp app = application\nvalue app.name', true, false, null, 'NullPointerException', true)

assert application.name == 'binding-source'
assert delegateApplication.name == 'delegate-source'
assert results.size() == 16
new File(output, 'results.json').text = JsonOutput.prettyPrint(JsonOutput.toJson([
    groovy: GroovySystem.version,
    java: System.getProperty('java.version'),
    klumAst: '4.3.0-rc.2',
    inputsUnchanged: true,
    cases: results
])) + '\n'
println 'All 16 asserted cases passed.'
