// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.renderexec.EntryExecution;
import io.schelm.renderexec.ExecutionContext;
import io.schelm.renderexec.PreparedExecution;
import io.schelm.renderexec.RunKey;
import io.schelm.renderexec.RenderExecutionException;
import io.schelm.renderplan.FileRenderer;
import io.schelm.renderplan.InputSnapshot;
import io.schelm.renderplan.PreparationContext;
import groovy.lang.Binding;
import groovy.lang.GroovyClassLoader;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.runtime.InvokerHelper;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.security.CodeSource;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Runtime compilation from captured UTF-8 entry and explicitly declared class-source dependencies. */
public final class GroovyScriptRenderer implements FileRenderer {
    private final ClassLoader libraries;
    private final TargetCatalog targets;
    private final List<String> dependencies;

    public GroovyScriptRenderer(ClassLoader libraries, TargetCatalog targets, List<String> dependencies) {
        this.libraries = Objects.requireNonNull(libraries, "libraries");
        this.targets = Objects.requireNonNull(targets, "targets");
        this.dependencies = List.copyOf(dependencies);
    }

    // The prepared Script owns the per-entry loader so it can resolve captured helper classes at execution time.
    @SuppressWarnings("java:S2095")
    @Override
    public PreparedExecution prepare(InputSnapshot entry, PreparationContext context) throws Exception {
        List<InputSnapshot> helpers = dependencies.stream().map(context::capture).toList();
        CompilerConfiguration configuration = new CompilerConfiguration();
        configuration.setScriptBaseClass(RenderScript.class.getName());
        // Per-entry compilation scope. No filesystem source lookup, global compiler cache or added checkout URL.
        GroovyClassLoader loader = new GroovyClassLoader(libraries, configuration) {
            @Override
            protected CompilationUnit createCompilationUnit(CompilerConfiguration config, CodeSource source) {
                CompilationUnit unit = super.createCompilationUnit(config, source);
                for (InputSnapshot helper : helpers)
                    unit.addSource(helper.source().uri().toString(), text(helper));
                return unit;
            }
        };
        // Groovy close() clears captured class definitions needed for deferred resolution.
        // The compiled Script class retains this per-entry loader for the prepared unit's lifetime.
        loader.setResourceLoader(name -> null);
        Class<?> compiled = loader.parseClass(text(entry), entry.source().uri().toString());
        Class<? extends RenderScript> scriptClass = compiled.asSubclass(RenderScript.class);
        return bindings -> {
            RenderScript script = instantiate(scriptClass, new Binding(bindings));
            return new EntryExecution() {
                @Override public Set<RunKey<?>> provides() { return script.provides(); }
                @Override public Set<RunKey<?>> requires() { return script.declaredRequirements(); }

                @Override public void execute(ExecutionContext execution) {
                    script.initialize(targets, execution);
                    try {
                        script.run(); // The ordinary return value is deliberately ignored.
                    } catch (RenderExecutionException failure) {
                        throw failure;
                    } catch (VirtualMachineError | ThreadDeath fatal) {
                        throw fatal;
                    } catch (Throwable failure) {
                        throw execution.fail(RenderExecutionException.Phase.SCRIPT, null, null, failure);
                    } finally {
                        script.detach();
                    }
                }
            };
        };
    }

    private static RenderScript instantiate(Class<? extends RenderScript> scriptClass, Binding binding) throws Exception {
        try {
            return (RenderScript) InvokerHelper.newScript(scriptClass, binding);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof Exception exception) throw exception;
            if (cause instanceof Error error) throw error;
            throw failure;
        }
    }

    private static String text(InputSnapshot input) { return new String(input.bytes(), StandardCharsets.UTF_8); }
}
