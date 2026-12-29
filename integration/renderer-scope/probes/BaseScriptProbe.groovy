// SPDX-License-Identifier: Apache-2.0
import groovy.json.JsonOutput
import org.codehaus.groovy.control.CompilerConfiguration
import bindingprobe.SourceApp
import bindingprobe.Target
import bindingprobe.CollisionTarget

File output = new File(args[0])
def loader = new GroovyClassLoader(this.class.classLoader)
loader.parseClass('''
package bindingprobe
import groovy.util.DelegatingScript
abstract class RenderScript<A> extends DelegatingScript {
    final A getApplication() {
        (A) this.getBinding().getVariable('application')
    }
    final <T> T application(Class<T> type) {
        type.cast(this.getBinding().getVariable('application'))
    }
    @Override Object getProperty(String name) {
        if (name == 'application') return getApplication()
        super.getProperty(name)
    }
}
abstract class AppRenderScript extends RenderScript<SourceApp> {}
''', 'RenderScript.groovy')

def input = SourceApp.Create.With(name: 'binding-source')
def other = SourceApp.Create.With(name: 'delegate-source')
List results = []
def check = { String name, String preamble, boolean collision, String nestedExpression,
              String expectedFailure = null ->
    String code = 'import bindingprobe.*\n' + preamble + '\nvalue app.name\nchild {\n' +
        'assert resolveStrategy == Closure.DELEGATE_ONLY\nvalue ' + nestedExpression + '\n}\n'
    new File(output, name + '.groovy').text = code
    def config = new CompilerConfiguration(scriptBaseClass: 'bindingprobe.AppRenderScript')
    def script = new GroovyShell(loader, new Binding(application: input), config).parse(code, name + '.groovy')
    Map row = [name: name, collision: collision]
    try {
        Class targetType = collision ? CollisionTarget : Target
        Map context = collision ? [application: other] : [:]
        def result = targetType.Create.With(context) {
            script.setDelegate(delegate)
            script.run()
        }
        assert expectedFailure == null : "Unexpected success for $name"
        assert result.value == 'binding-source'
        assert result.child.value == 'binding-source'
        row.status = 'success'
        row.value = result.value
        row.child = result.child.value
    } catch (Throwable failure) {
        if (expectedFailure == null) throw failure
        List chain = []
        for (Throwable cause = failure; cause != null && !chain.any { it.is(cause) }; cause = cause.cause) chain.add(cause)
        assert chain.any { it.class.name.endsWith(expectedFailure) } : "$name: ${chain*.class*.name}"
        row.status = 'expected-failure'
        row.failureTypes = chain*.class*.name
    }
    results << row
    println "$name: ${row.status}"
}
check('base-property-normal', 'SourceApp app = application', false, 'app.name')
check('base-property-collision', 'SourceApp app = application', true, 'app.name')
check('base-method-normal', 'SourceApp app = application(SourceApp)', false, 'app.name')
check('base-method-collision', 'SourceApp app = application(SourceApp)', true, 'app.name')
check('base-nested-still-delegate-only', 'SourceApp app = application', false, 'application.name', 'MissingPropertyException')
check('base-wrong-source-type', 'def app = application(String)', false, 'app.name', 'ClassCastException')
assert results.size() == 6
assert input.name == 'binding-source' && other.name == 'delegate-source'
new File(output, 'base-script-results.json').text = JsonOutput.prettyPrint(JsonOutput.toJson([
    java: System.getProperty('java.version'), groovy: GroovySystem.version,
    klumAst: '4.3.0-rc.1', cases: results, inputsUnchanged: true
])) + '\n'
println 'All six BaseScript checks passed.'
