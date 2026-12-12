// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import groovy.lang.GroovyClassLoader;
import groovy.lang.GroovySystem;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.Janitor;
import org.codehaus.groovy.control.MultipleCompilationErrorsException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Isolated Java 21 / producer Groovy launcher. Never loaded by Gradle. */
public final class CompileRenderSources {
    public static void main(String[] args) throws Exception {
        try {
            compile(args);
        } catch (MultipleCompilationErrorsException failure) {
            // Some classpath transforms emit warnings without a location. Groovy can fail
            // while formatting those warnings, before it reaches the actual compilation errors.
            var output = new PrintWriter(System.err);
            output.println("startup failed:");
            var janitor = new Janitor();
            try {
                for (var error : failure.getErrorCollector().getErrors()) error.write(output, janitor);
                output.flush();
            } finally {
                janitor.cleanup();
            }
            System.exit(1);
        }
    }

    private static void compile(String[] args) throws Exception {
        if (!"5.1.3".equals(GroovySystem.getVersion()))
            throw new IllegalStateException("Render validation requires project Groovy 5.1.3, got " + GroovySystem.getVersion());
        Path source = Path.of(args[0]);
        Path output = Path.of(args[1]);
        int entryCount = Integer.parseInt(args[2]);
        List<String> entries = Arrays.asList(args).subList(3, 3 + entryCount);
        List<String> helpers = Arrays.asList(args).subList(3 + entryCount, args.length);
        Class<?> base = Class.forName("io.schelm.renderscript.RenderScript");
        // Each entry and its captured helpers share one unit, exactly as at runtime.
        for (int index = 0; index < entries.size(); index++) {
            CompilerConfiguration config = new CompilerConfiguration();
            config.setScriptBaseClass(base.getName());
            config.setTargetDirectory(output.resolve(Integer.toString(index)).toFile());
            var sources = new LinkedHashMap<String, String>();
            for (String helper : helpers) {
                Path file = selected(source, helper);
                sources.put(file.toUri().toString(), Files.readString(file, StandardCharsets.UTF_8));
            }
            Path entry = selected(source, entries.get(index));
            String entryName = entry.toUri().toString();
            try (GroovyClassLoader loader = selectedLoader(config, entryName, sources)) {
                loader.parseClass(Files.readString(entry, StandardCharsets.UTF_8), entryName).asSubclass(base);
            }
        }
        if (entries.isEmpty() && !helpers.isEmpty()) {
            CompilerConfiguration config = new CompilerConfiguration();
            config.setScriptBaseClass(base.getName()); config.setTargetDirectory(output.resolve("helpers").toFile());
            try (GroovyClassLoader loader = new GroovyClassLoader(CompileRenderSources.class.getClassLoader(), config)) {
                loader.setResourceLoader(name -> null);
                CompilationUnit unit = new CompilationUnit(config, null, loader);
                for (String helper : helpers) {
                    Path file = selected(source, helper);
                    unit.addSource(file.toUri().toString(), Files.readString(file, StandardCharsets.UTF_8));
                }
                unit.compile();
            }
        }
        Files.createDirectories(output);
        System.out.println("Compiled " + entries.size() + " independent render entries with Groovy " + GroovySystem.getVersion() + "; entry bodies were not executed");
    }

    private static GroovyClassLoader selectedLoader(CompilerConfiguration config, String entryName, Map<String, String> helpers)
            throws ReflectiveOperationException {
        // The validator process has the published runtime; the Gradle plugin itself has no runtime dependency.
        Class<?> loader = Class.forName("io.schelm.renderscript.SelectedEntryClassLoader");
        return loader.asSubclass(GroovyClassLoader.class)
            .getConstructor(ClassLoader.class, CompilerConfiguration.class, String.class, Map.class)
            .newInstance(CompileRenderSources.class.getClassLoader(), config, entryName, helpers);
    }

    private static Path selected(Path directory, String relative) {
        Path selected = directory.resolve(relative).normalize();
        if (!selected.startsWith(directory) || !Files.isRegularFile(selected))
            throw new IllegalArgumentException("Missing or invalid declared render source: " + relative);
        return selected;
    }
}
