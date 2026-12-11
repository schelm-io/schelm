// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.renderexec.RunKey;
import java.io.Serializable;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.AnnotationNode;
import org.codehaus.groovy.ast.ClassCodeVisitorSupport;
import org.codehaus.groovy.ast.ClassHelper;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.Parameter;
import org.codehaus.groovy.ast.expr.ClassExpression;
import org.codehaus.groovy.ast.expr.ConstantExpression;
import org.codehaus.groovy.ast.expr.DeclarationExpression;
import org.codehaus.groovy.ast.expr.EmptyExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.stmt.BlockStatement;
import org.codehaus.groovy.ast.stmt.ExpressionStatement;
import org.codehaus.groovy.ast.stmt.Statement;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.SyntaxException;

import static org.apache.groovy.ast.tools.ExpressionUtils.transformInlineConstants;
import static org.codehaus.groovy.ast.tools.GeneralUtils.*;

/** Lowers authored Shared Value declarations in the selected Script compilation unit. */
final class SharedValueDeclarations {
    private static final ClassNode RENDER_SCRIPT = ClassHelper.make(RenderScript.class);
    private static final ClassNode PROVIDES = ClassHelper.make(Provides.class);
    private static final ClassNode RUN_KEY = ClassHelper.make(RunKey.class);

    private record Key(String name, ClassNode contract) {
        Expression expression() {
            if (name == null) return callX(RUN_KEY, "forType", args(classX(contract)));
            return ctorX(RUN_KEY, args(constX(name), classX(contract)));
        }
    }

    private SharedValueDeclarations() {}

    static void install(CompilationUnit unit, String entryName) {
        unit.addPhaseOperation((SourceUnit source) -> {
            if (!entryName.equals(source.getName())) return;
            for (ClassNode type : source.getAST().getClasses()) transform(source, type);
        }, CompilePhase.SEMANTIC_ANALYSIS.getPhaseNumber());
    }

    private static void transform(SourceUnit source, ClassNode type) {
        BlockStatement body = entryBody(type);
        var declarations = new LinkedHashMap<DeclarationExpression, Key>();
        if (body != null) {
            for (Statement statement : body.getStatements()) {
                if (statement instanceof ExpressionStatement expression
                        && expression.getExpression() instanceof DeclarationExpression declaration
                        && !declaration.getAnnotations(PROVIDES).isEmpty()) {
                    declarations.put(declaration, providedKey(source, declaration));
                }
            }
        }
        rejectNested(source, type, declarations);
        if (declarations.isEmpty()) return;
        if (type.getDeclaredMethod("provides", Parameter.EMPTY_ARRAY) != null
                || type.getDeclaredMethod("requires", Parameter.EMPTY_ARRAY) != null) {
            error(source, declarations.keySet().iterator().next(),
                "Cannot combine @Provides with authored provides() or requires() methods");
            return;
        }
        if (declarations.containsValue(null)) return;

        var outputs = new ArrayList<Expression>();
        var lowered = new ArrayList<Statement>();
        Statement tail = body.getStatements().getLast();
        for (Statement statement : body.getStatements()) {
            lowered.add(statement);
            if (!(statement instanceof ExpressionStatement expression)
                    || !(expression.getExpression() instanceof DeclarationExpression declaration)
                    || !declarations.containsKey(declaration)) continue;
            Key key = declarations.get(declaration);
            var local = declaration.getVariableExpression();
            local.setModifiers(local.getModifiers() | Modifier.FINAL);
            outputs.add(key.expression());
            var staging = stmt(callThisX("stageProvidedValue", args(key.expression(), varX(local))));
            staging.setSourcePosition(declaration);
            lowered.add(staging);
            // Groovy returns the last expression implicitly, including a declaration.
            if (statement == tail) lowered.add(stmt(varX(local)));
        }
        body.getStatements().clear();
        body.getStatements().addAll(lowered);
        type.addMethod("provides", Modifier.PUBLIC, ClassHelper.make(Set.class).getPlainNodeReference(),
            Parameter.EMPTY_ARRAY, ClassNode.EMPTY_ARRAY,
            returnS(callX(ClassHelper.make(Set.class), "of", args(outputs))));
    }

    private static BlockStatement entryBody(ClassNode type) {
        if (!type.isScriptBody() || !type.isDerivedFrom(RENDER_SCRIPT)) return null;
        var run = type.getDeclaredMethod("run", Parameter.EMPTY_ARRAY);
        return run != null && run.getCode() instanceof BlockStatement block ? block : null;
    }

    private static void rejectNested(SourceUnit source, ClassNode type, Map<DeclarationExpression, Key> declarations) {
        new ClassCodeVisitorSupport() {
            @Override
            protected SourceUnit getSourceUnit() { return source; }

            @Override
            public void visitDeclarationExpression(DeclarationExpression declaration) {
                if (!declarations.containsKey(declaration) && !declaration.getAnnotations(PROVIDES).isEmpty())
                    error(source, declaration, "@Provides must annotate a top-level RenderScript local");
                super.visitDeclarationExpression(declaration);
            }
        }.visitClass(type);
    }

    private static Key providedKey(SourceUnit source, DeclarationExpression declaration) {
        if (declaration.isMultipleAssignmentDeclaration() || declaration.getVariableExpression().isDynamicTyped()) {
            error(source, declaration, "@Provides requires a single explicitly typed local");
            return null;
        }
        if (declaration.getRightExpression() instanceof EmptyExpression) {
            error(source, declaration, "@Provides requires an initializer");
            return null;
        }
        var annotation = declaration.getAnnotations(PROVIDES).getFirst();
        ClassNode local = declaration.getVariableExpression().getOriginType();
        Key key = key(source, annotation, local);
        if (key == null) return null;
        if (!assignable(local, key.contract())) {
            error(source, declaration, "Provided local type " + local.getName()
                + " is not assignable to shared contract " + key.contract().getName());
            return null;
        }
        return key;
    }

    private static Key key(SourceUnit source, AnnotationNode annotation, ClassNode local) {
        String name = null;
        Expression suppliedName = annotation.getMember("value");
        if (suppliedName != null) {
            Expression folded = transformInlineConstants(suppliedName, ClassHelper.STRING_TYPE);
            if (!(folded instanceof ConstantExpression constant) || !(constant.getValue() instanceof String value)
                    || !RunKey.isQualifiedName(value)) {
                error(source, suppliedName, "Expected a qualified shared key name");
                return null;
            }
            name = value;
        }

        ClassNode contract = local;
        Expression suppliedType = annotation.getMember("type");
        if (suppliedType != null) {
            if (!(suppliedType instanceof ClassExpression type)) {
                error(source, suppliedType, "Expected a shared contract class");
                return null;
            }
            contract = type.getType();
        }
        if (ClassHelper.isPrimitiveType(local) || ClassHelper.isPrimitiveType(contract)) {
            error(source, annotation, "Shared declarations require reference types");
            return null;
        }
        return new Key(name, contract);
    }

    private static boolean assignable(ClassNode source, ClassNode target) {
        if (source.equals(target)) return true;
        if (ClassHelper.isPrimitiveType(source) || ClassHelper.isPrimitiveType(target)) return false;
        if (source.isArray() && target.isArray())
            return assignable(source.getComponentType(), target.getComponentType());
        if (source.isArray() && (target.equals(ClassHelper.make(Cloneable.class))
                || target.equals(ClassHelper.make(Serializable.class)))) return true;
        return source.isDerivedFrom(target) || source.implementsInterface(target);
    }

    private static void error(SourceUnit source, ASTNode location, String message) {
        source.addErrorAndContinue(new SyntaxException(message, location));
    }
}
