// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import java.util.ArrayList;
import java.util.List;
import org.apache.groovy.parser.antlr4.Antlr4ParserPlugin;
import org.apache.groovy.parser.antlr4.AstBuilder;
import org.apache.groovy.parser.antlr4.GroovyParser.CatchClauseContext;
import org.codehaus.groovy.ast.AnnotationNode;
import org.codehaus.groovy.ast.ClassHelper;
import org.codehaus.groovy.ast.ModuleNode;
import org.codehaus.groovy.ast.stmt.CatchStatement;
import org.codehaus.groovy.control.ParserPlugin;
import org.codehaus.groovy.control.ParserPluginFactory;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.Reduction;

import static org.apache.groovy.parser.antlr4.util.PositionConfigureUtils.configureAST;

/** Preserves potential donor mapping names that Groovy drops from catch variables. */
final class RenderScriptParser extends ParserPluginFactory {
    @Override
    public ParserPlugin createParserPlugin() {
        return new Antlr4ParserPlugin() {
            @Override
            public ModuleNode buildAST(SourceUnit source, ClassLoader loader, Reduction cst) {
                var config = source.getConfiguration();
                var builder = new CatchAnnotations(source, config.isGroovydocEnabled(), config.isRuntimeGroovydocEnabled());
                return builder.buildWithCatchAnnotations();
            }
        };
    }

    private static final class CatchAnnotations extends AstBuilder {
        private record Candidate(CatchStatement statement, AnnotationNode annotation) {}
        private final List<Candidate> candidates = new ArrayList<>();

        CatchAnnotations(SourceUnit source, boolean groovydoc, boolean runtimeGroovydoc) {
            super(source, groovydoc, runtimeGroovydoc);
        }

        ModuleNode buildWithCatchAnnotations() {
            ModuleNode module = buildAST();
            for (var candidate : candidates) {
                var annotation = candidate.annotation();
                if (couldBeMapping(module, annotation.getClassNode().getName()))
                    candidate.statement().getVariable().addAnnotation(annotation);
            }
            return module;
        }

        @Override
        public List<CatchStatement> visitCatchClause(CatchClauseContext clause) {
            var statements = super.visitCatchClause(clause);
            var modifiers = clause.variableModifiersOpt().variableModifiers();
            if (modifiers == null) return statements;
            for (var modifier : modifiers.variableModifier()) {
                var annotation = modifier.annotation();
                if (annotation == null) continue;
                String name = visitAnnotationName(annotation.annotationName());
                // Groovy resolves the name and import aliases. The member values are irrelevant to placement.
                var node = new AnnotationNode(ClassHelper.makeWithoutCaching(name));
                node.putNodeMetaData(RenderScriptParser.class, Boolean.TRUE);
                // Groovy expands multi-catch into one AST statement per exception type.
                candidates.add(new Candidate(statements.getFirst(), configureAST(node, annotation)));
            }
            return statements;
        }
    }

    private static boolean couldBeMapping(ModuleNode module, String name) {
        var imported = module.getImportType(name);
        String qualified = imported != null ? imported.getName() : name;
        if (qualified.equals(DonorSource.class.getName()) || qualified.equals(DonorSources.class.getName())) return true;
        if (imported != null || !(name.equals("DonorSource") || name.equals("DonorSources"))) return false;
        String packagePrefix = DonorSource.class.getPackageName() + ".";
        return packagePrefix.equals(module.getPackageName())
            || module.getStarImports().stream().anyMatch(imp -> packagePrefix.equals(imp.getPackageName()));
    }
}
