// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import groovy.lang.GroovyClassLoader;
import java.security.CodeSource;
import java.util.LinkedHashMap;
import java.util.Map;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilerConfiguration;

/** Compiler loader shared by runtime entry preparation and the isolated producer validator. */
public final class SelectedEntryClassLoader extends GroovyClassLoader {
    private final Map<String, String> helpers;

    public SelectedEntryClassLoader(ClassLoader libraries, CompilerConfiguration configuration,
                                    Map<String, String> helpers) {
        super(libraries, configuration);
        this.helpers = new LinkedHashMap<>(helpers);
        setResourceLoader(name -> null);
    }

    @Override
    protected CompilationUnit createCompilationUnit(CompilerConfiguration configuration, CodeSource codeSource) {
        CompilationUnit unit = super.createCompilationUnit(configuration, codeSource);
        helpers.forEach(unit::addSource);
        return unit;
    }
}
