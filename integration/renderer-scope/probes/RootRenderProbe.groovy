// SPDX-License-Identifier: Apache-2.0
import groovy.json.JsonOutput
import org.codehaus.groovy.control.CompilerConfiguration
import bindingprobe.SourceApp

File output = new File(args[0])
def loader = new GroovyClassLoader(this.class.classLoader)
loader.parseClass('''
package bindingprobe
abstract class RootRenderScript extends Script {
    private final List<Object> collected = []
    final SourceApp getApplication() {
        (SourceApp) this.getBinding().getVariable('application')
    }
    final <T> T render(Class<T> type, Closure<?> configuration) {
        T model = type.Create.With(configuration)
        collected.add(model)
        model
    }
    final List<Object> getCollected() {
        Collections.unmodifiableList(collected)
    }
}
''', 'RootRenderScript.groovy')

def application = SourceApp.Create.With(name: 'binding-source')
List results = []
def runCase = { String name, String code, List<String> expectedValues,
                String expectedFailure = null, int expectedConstructed = -1 ->
    File source = new File(output, name + '.groovy')
    source.text = 'import bindingprobe.*\n' + code + '\n'
    def config = new CompilerConfiguration(scriptBaseClass: 'bindingprobe.RootRenderScript')
    def script = new GroovyShell(loader, new Binding(application: application), config).parse(source)
    assert !(script instanceof groovy.util.DelegatingScript)
    Map row = [name: name]
    List<String> published = []
    try {
        script.run()
        // The host only publishes after successful completion of the entire script.
        published.addAll(script.getCollected().collect { it.value })
        assert expectedFailure == null : "Unexpected success for $name"
        assert published == expectedValues : "$name: $published"
        row.status = 'success'
    } catch (Throwable failure) {
        if (expectedFailure == null) throw failure
        List chain = []
        for (Throwable cause = failure; cause != null && !chain.any { it.is(cause) }; cause = cause.cause) chain.add(cause)
        assert chain.any { it.class.name.endsWith(expectedFailure) } : "$name: ${chain*.class*.name}"
        assert published.empty
        assert script.getCollected().size() == expectedConstructed
        row.status = 'expected-failure'
        row.failureTypes = chain*.class*.name
    }
    row.published = published
    row.constructed = script.getCollected().size()
    row.types = script.getCollected()*.class*.simpleName
    results << row
    println "$name: ${row.status}, constructed=${row.constructed}, published=${published.size()}"
}

runCase('root-multiple-types', '''
SourceApp app = application
render(Target) {
    assert resolveStrategy == Closure.DELEGATE_ONLY
    value app.name
    child { assert resolveStrategy == Closure.DELEGATE_ONLY; value 'nested' }
}
render(Child) { value 'second-kind' }
return 'ordinary script return is not the render bundle'
''', ['binding-source', 'second-kind'])

runCase('root-five-in-loop', '''
SourceApp app = application
for (int index in 0..<5) {
    render(Target) {
        if (index % 2 == 0) value "${app.name}:even:$index"
        else value "${app.name}:odd:$index"
        child { value "child:$index" }
    }
}
''', (0..<5).collect { "binding-source:${it % 2 == 0 ? 'even' : 'odd'}:$it".toString() })

runCase('root-empty-loop', 'for (entry in []) { render(Target) { value entry } }', [])
runCase('root-local-map', '''
def view = [name: application.name]
render(Target) { value view.name; child { value view.name } }
''', ['binding-source'])
runCase('root-local-class', '''
class View { String name }
View view = new View(name: application.name)
render(Target) { value view.name; child { value view.name } }
''', ['binding-source'])
runCase('root-second-fails', '''
SourceApp app = application
render(Target) { value app.name }
render(Child) { value missingProjectionValue }
''', [], 'MissingPropertyException', 1)
runCase('root-binding-direct-fails', '''
render(Target) { value application.name }
''', [], 'MissingPropertyException', 0)

assert application.name == 'binding-source'
assert results.size() == 7
new File(output, 'root-render-results.json').text = JsonOutput.prettyPrint(JsonOutput.toJson([
    java: System.getProperty('java.version'), groovy: GroovySystem.version,
    klumAst: '4.3.0-rc.2', baseType: 'groovy.lang.Script', cases: results,
    sourceUnchanged: true, publicationAfterSuccessfulScriptOnly: true
])) + '\n'
println 'All seven regular-Script render-root checks passed.'
