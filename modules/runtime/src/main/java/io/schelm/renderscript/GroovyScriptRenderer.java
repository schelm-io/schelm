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
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.runtime.InvokerHelper;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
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

    @Override
    public PreparedExecution prepare(InputSnapshot entry, PreparationContext context) throws Exception {
        var helpers = new LinkedHashMap<String, String>();
        for (String dependency : dependencies) {
            InputSnapshot helper = context.capture(dependency);
            helpers.put(helper.source().uri().toString(), text(helper));
        }
        CompilerConfiguration configuration = new CompilerConfiguration();
        configuration.setScriptBaseClass(RenderScript.class.getName());
        String entryName = entry.source().uri().toString();
        // The prepared Script retains this loader. Closing it clears cached helpers needed by later executions.
        @SuppressWarnings("java:S2095")
        GroovyClassLoader loader = new SelectedEntryClassLoader(libraries, configuration, entryName, helpers);
        Class<? extends RenderScript> scriptClass;
        try {
            scriptClass = loader.parseClass(text(entry), entryName).asSubclass(RenderScript.class);
        } catch (RuntimeException | Error failure) {
            // No prepared unit owns the loader on this path. Preserve the preparation failure if close fails.
            try (loader) {
                throw failure;
            }
        }
        return bindings -> {
            RenderScript script = instantiate(scriptClass, new Binding(bindings));
            return new EntryExecution() {
                @Override public Set<RunKey<?>> provides() { return script.providedSharedKeys(); }
                @Override public Set<RunKey<?>> requires() { return script.declaredRequirements(); }
                @Override public String requirementContext(RunKey<?> key) { return script.requirementContext(key); }

                @Override public void execute(ExecutionContext execution) {
                    script.initialize(targets, execution);
                    try {
                        script.run(); // The ordinary return value is deliberately ignored.
                        script.publishProvidedValues();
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
