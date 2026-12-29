// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript;

import io.schelm.binding.BindingNames;
import io.schelm.binding.Provides;
import io.schelm.binding.Requires;
import io.schelm.projection.Canvas;
import io.schelm.projection.CanvasConstructor;
import io.schelm.projection.Project;
import io.schelm.renderexec.RunKey;
import java.io.Serializable;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.AnnotationNode;
import org.codehaus.groovy.ast.ClassCodeVisitorSupport;
import org.codehaus.groovy.ast.ClassHelper;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.DynamicVariable;
import org.codehaus.groovy.ast.FieldNode;
import org.codehaus.groovy.ast.MethodNode;
import org.codehaus.groovy.ast.Parameter;
import org.codehaus.groovy.ast.expr.ClassExpression;
import org.codehaus.groovy.ast.expr.ClosureExpression;
import org.codehaus.groovy.ast.expr.ConstantExpression;
import org.codehaus.groovy.ast.expr.DeclarationExpression;
import org.codehaus.groovy.ast.expr.EmptyExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.MethodCallExpression;
import org.codehaus.groovy.ast.expr.PropertyExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.ast.stmt.BlockStatement;
import org.codehaus.groovy.ast.stmt.ExpressionStatement;
import org.codehaus.groovy.ast.stmt.ForStatement;
import org.codehaus.groovy.ast.stmt.Statement;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.SyntaxException;

import static org.apache.groovy.ast.tools.ExpressionUtils.transformInlineConstants;
import static org.codehaus.groovy.ast.tools.GeneralUtils.*;

/** Lowers authored Shared Value and Canvas declarations in the selected Script compilation unit. */
final class RenderScriptDeclarations {
    private static final ClassNode RENDER_SCRIPT = ClassHelper.make(RenderScript.class);
    private static final ClassNode PROVIDES = ClassHelper.make(Provides.class);
    private static final ClassNode REQUIRES = ClassHelper.make(Requires.class);
    private static final ClassNode PROJECT = ClassHelper.make(Project.class);
    private static final ClassNode CANVAS = ClassHelper.make(Canvas.class);
    private static final ClassNode CANVAS_CONSTRUCTOR = ClassHelper.make(CanvasConstructor.class);
    private static final ClassNode RUN_KEY = ClassHelper.make(RunKey.class);

    private static final String PROVIDE_KEYS = "providedSharedKeys";
    private static final String REQUIRE_KEYS = "requiredSharedKeys";
    private static final String STAGE_VALUE = "stageProvidedValue";
    private static final String READ_VALUE = "readRequiredValue";

    private static final String PROJECT_SITES = "projectedCanvasSites";
    private static final String CONSTRUCT_CANVAS = "constructProjectedCanvas";

    private record Local(Key key, boolean providing, boolean projecting) {}

    private record Key(String name, ClassNode contract) {
        Expression expression() {
            if (name == null) return callX(RUN_KEY, "forType", args(classX(contract)));
            return ctorX(RUN_KEY, args(constX(name), classX(contract)));
        }
    }

    private RenderScriptDeclarations() {}

    static void install(CompilationUnit unit, String entryName) {
        unit.addPhaseOperation((SourceUnit source) -> {
            if (!entryName.equals(source.getName())) return;
            for (ClassNode type : source.getAST().getClasses()) transform(source, type);
        }, CompilePhase.SEMANTIC_ANALYSIS.getPhaseNumber());
    }

    private static void transform(SourceUnit source, ClassNode type) {
        BlockStatement body = entryBody(type);
        var declarations = new LinkedHashMap<DeclarationExpression, Local>();
        if (body != null) {
            var projectAnnotations = new HashSet<AnnotationNode>();
            for (Statement statement : body.getStatements()) {
                if (statement instanceof ExpressionStatement expression
                        && expression.getExpression() instanceof DeclarationExpression declaration
                        && hasMarker(declaration)) {
                    // Groovy splits comma-separated locals into statements sharing the same annotation node.
                    if (declaration.getAnnotations(PROJECT).stream().allMatch(projectAnnotations::add)) {
                        declarations.put(declaration, declaredLocal(source, declaration));
                    } else {
                        error(source, declaration, "@Project requires a single explicitly typed local");
                        declarations.put(declaration, null);
                    }
                }
            }
            for (String name : List.of("requires", "provides", REQUIRE_KEYS, PROVIDE_KEYS)) {
                var method = type.getDeclaredMethod(name, Parameter.EMPTY_ARRAY);
                if (method != null)
                    error(source, method, "Use @Requires and @Provides instead of authored " + name + "()");
            }
            var sites = type.getDeclaredMethod(PROJECT_SITES, Parameter.EMPTY_ARRAY);
            if (sites != null) error(source, sites, "Use @Project instead of authored " + PROJECT_SITES + "()");
        }
        checkAuthoredCode(source, type, body != null, declarations);
        if (body == null || declarations.containsValue(null)) return;

        var outputs = new ArrayList<Expression>();
        var inputs = new ArrayList<Expression>();
        var sites = new ArrayList<Expression>();
        var lowered = new ArrayList<Statement>();
        Statement tail = body.getStatements().isEmpty() ? null : body.getStatements().getLast();
        for (Statement statement : body.getStatements()) {
            lowered.add(statement);
            if (!(statement instanceof ExpressionStatement expression)
                    || !(expression.getExpression() instanceof DeclarationExpression declaration)
                    || !declarations.containsKey(declaration)) continue;
            Local local = declarations.get(declaration);
            Key key = local.key();
            if (local.projecting()) {
                var construct = callX(RENDER_SCRIPT, CONSTRUCT_CANVAS,
                        args(VariableExpression.THIS_EXPRESSION, constX(sites.size())));
                construct.setSourcePosition(declaration);
                declaration.setRightExpression(construct);
                sites.add(classX(declaration.getVariableExpression().getOriginType()));
            }
            if (local.providing()) {
                var variable = declaration.getVariableExpression();
                variable.setModifiers(variable.getModifiers() | Modifier.FINAL);
                outputs.add(key.expression());
                var staging = stmt(callX(RENDER_SCRIPT, STAGE_VALUE, args(VariableExpression.THIS_EXPRESSION, key.expression(), varX(variable))));
                staging.setSourcePosition(declaration);
                lowered.add(staging);
                // Groovy returns the last expression implicitly, including a declaration.
                if (statement == tail) lowered.add(stmt(varX(variable)));
            } else if (key != null) {
                inputs.add(key.expression());
                var read = callX(RENDER_SCRIPT, READ_VALUE, args(VariableExpression.THIS_EXPRESSION, key.expression()));
                read.setSourcePosition(declaration);
                declaration.setRightExpression(read);
            }
        }
        body.getStatements().clear();
        body.getStatements().addAll(lowered);
        declareKeys(type, PROVIDE_KEYS, outputs);
        declareKeys(type, REQUIRE_KEYS, inputs);
        var list = ClassHelper.make(List.class);
        type.addMethod(PROJECT_SITES, Modifier.PROTECTED, list.getPlainNodeReference(),
            Parameter.EMPTY_ARRAY, ClassNode.EMPTY_ARRAY, returnS(callX(list, "of", args(sites))));
    }

    private static void declareKeys(ClassNode type, String method, List<Expression> keys) {
        var ordered = callX(ClassHelper.make(List.class), "of", args(keys));
        Expression value = keys.isEmpty()
            ? callX(ClassHelper.make(Set.class), "of", args(List.<Expression>of()))
            : callX(RENDER_SCRIPT, "declarationKeys", args(ordered, constX(method.equals(PROVIDE_KEYS))));
        type.addMethod(method, Modifier.PROTECTED, ClassHelper.make(Set.class).getPlainNodeReference(),
            Parameter.EMPTY_ARRAY, ClassNode.EMPTY_ARRAY, returnS(value));
    }

    private static BlockStatement entryBody(ClassNode type) {
        if (!type.isScriptBody() || !type.isDerivedFrom(RENDER_SCRIPT)) return null;
        var run = type.getDeclaredMethod("run", Parameter.EMPTY_ARRAY);
        return run != null && run.getCode() instanceof BlockStatement block ? block : null;
    }

    private static boolean hasMarker(DeclarationExpression declaration) {
        return !declaration.getAnnotations(PROVIDES).isEmpty() || !declaration.getAnnotations(REQUIRES).isEmpty()
            || !declaration.getAnnotations(PROJECT).isEmpty();
    }

    private static void checkAuthoredCode(SourceUnit source, ClassNode type, boolean entry,
                                          Map<DeclarationExpression, Local> declarations) {
        new ClassCodeVisitorSupport() {
            @Override
            protected SourceUnit getSourceUnit() { return source; }

            @Override
            public void visitField(FieldNode field) {
                if (entry && !field.getAnnotations(REQUIRES).isEmpty())
                    error(source, field, "@Requires must annotate a top-level RenderScript local");
                if (entry && !field.getAnnotations(PROJECT).isEmpty())
                    error(source, field, "@Project must annotate a top-level RenderScript local");
                super.visitField(field);
            }

            @Override
            public void visitMethod(MethodNode method) {
                if (entry && !method.getAnnotations(PROVIDES).isEmpty())
                    error(source, method, "@Provides must annotate a top-level RenderScript local");
                checkParameters(method.getParameters());
                super.visitMethod(method);
            }

            @Override
            public void visitClosureExpression(ClosureExpression closure) {
                checkParameters(closure.getParameters());
                super.visitClosureExpression(closure);
            }

            @Override
            public void visitForLoop(ForStatement loop) {
                checkParameters(loop.getVariable());
                super.visitForLoop(loop);
            }

            private void checkParameters(Parameter... parameters) {
                if (!entry || parameters == null) return;
                for (Parameter parameter : parameters) {
                    if (!parameter.getAnnotations(REQUIRES).isEmpty())
                        error(source, parameter, "@Requires must annotate a top-level RenderScript local");
                    for (var project : parameter.getAnnotations(PROJECT)) {
                        rejectProjectMembers(source, List.of(project));
                        error(source, project, "@Project must annotate a top-level RenderScript local");
                    }
                }
            }

            @Override
            public void visitDeclarationExpression(DeclarationExpression declaration) {
                if (!declarations.containsKey(declaration) && hasMarker(declaration)) {
                    var projects = declaration.getAnnotations(PROJECT);
                    rejectProjectMembers(source, projects);
                    String marker = projects.isEmpty() ? "@Requires or @Provides" : "@Project";
                    error(source, declaration, marker + " must annotate a top-level RenderScript local");
                }
                super.visitDeclarationExpression(declaration);
            }

            @Override
            public void visitMethodCallExpression(MethodCallExpression call) {
                if (entry && CONSTRUCT_CANVAS.equals(call.getMethodAsString()) && onScript(call.getObjectExpression()))
                    error(source, call, "Use @Project to construct a Canvas from its declared sources");
                if (entry && legacySharedCall(call))
                    error(source, call, "Use @Requires and @Provides instead of the Script shared-value API");
                super.visitMethodCallExpression(call);
            }
        }.visitClass(type);
    }

    private static boolean legacySharedCall(MethodCallExpression call) {
        String method = Objects.toString(call.getMethodAsString(), "");
        Expression receiver = call.getObjectExpression();
        if (onScript(receiver) && List.of("getShared", STAGE_VALUE, READ_VALUE).contains(method)) return true;
        if (!List.of("require", "value", "lazy", "eager").contains(method)) return false;
        return receiver instanceof PropertyExpression property && "shared".equals(property.getPropertyAsString())
                && property.getObjectExpression() instanceof VariableExpression owner && owner.isThisExpression()
            || receiver instanceof VariableExpression variable && "shared".equals(variable.getName())
                && variable.getAccessedVariable() instanceof DynamicVariable;
    }

    private static boolean onScript(Expression receiver) {
        return receiver instanceof VariableExpression variable && (variable.isThisExpression() || variable.isSuperExpression())
            || receiver instanceof ClassExpression owner && owner.getType().equals(RENDER_SCRIPT);
    }

    private static Local declaredLocal(SourceUnit source, DeclarationExpression declaration) {
        var provides = declaration.getAnnotations(PROVIDES);
        var requires = declaration.getAnnotations(REQUIRES);
        var projects = declaration.getAnnotations(PROJECT);
        boolean projecting = !projects.isEmpty();
        if (projecting && !validProject(source, declaration, projects, !requires.isEmpty())) return null;
        if (provides.size() > 1 || requires.size() > 1) {
            error(source, declaration, "A Shared Value local may have only one declaration annotation");
            return null;
        }
        if (!provides.isEmpty() && !requires.isEmpty()) {
            error(source, declaration, "A Shared Value local cannot combine @Requires and @Provides");
            return null;
        }
        boolean providing = !provides.isEmpty();
        if (projecting && !providing) return new Local(null, false, true);
        var annotation = (providing ? provides : requires).getFirst();
        String marker = providing ? "@Provides" : "@Requires";
        if (declaration.isMultipleAssignmentDeclaration() || declaration.getVariableExpression().isDynamicTyped()) {
            error(source, declaration, marker + " requires a single explicitly typed local");
            return null;
        }
        boolean hasInitializer = !(declaration.getRightExpression() instanceof EmptyExpression);
        if (providing != (hasInitializer || projecting)) {
            error(source, declaration, providing ? "@Provides requires an initializer" : "@Requires must omit the initializer");
            return null;
        }
        ClassNode local = declaration.getVariableExpression().getOriginType();
        Key key = key(source, annotation, local);
        if (key == null) return null;
        if (providing ? !assignable(local, key.contract()) : !assignable(key.contract(), local)) {
            error(source, declaration, providing
                ? "Provided local type " + local.getName() + " is not assignable to shared contract " + key.contract().getName()
                : "Required local type " + local.getName() + " cannot accept shared contract " + key.contract().getName());
            return null;
        }
        return new Local(key, providing, projecting);
    }

    private static boolean validProject(SourceUnit source, DeclarationExpression declaration,
                                        List<AnnotationNode> projects, boolean requiring) {
        if (rejectProjectMembers(source, projects)) return false;
        if (projects.size() > 1 || requiring) {
            error(source, declaration, requiring ? "A local cannot combine @Project and @Requires"
                    : "A local may have only one @Project annotation");
            return false;
        }
        if (declaration.isMultipleAssignmentDeclaration() || declaration.getVariableExpression().isDynamicTyped()) {
            error(source, declaration, "@Project requires a single explicitly typed local");
            return false;
        }
        if (!(declaration.getRightExpression() instanceof EmptyExpression)) {
            error(source, declaration, "@Project must omit the initializer");
            return false;
        }
        ClassNode local = declaration.getVariableExpression().getOriginType();
        if (!local.getAnnotations(CANVAS).isEmpty() || local.getDeclaredConstructors().stream()
                .anyMatch(ctor -> !ctor.getAnnotations(CANVAS_CONSTRUCTOR).isEmpty())) return true;
        error(source, declaration, "@Project requires a Canvas local");
        return false;
    }

    private static boolean rejectProjectMembers(SourceUnit source, List<AnnotationNode> projects) {
        boolean hasMembers = false;
        for (var annotation : projects) {
            for (var member : annotation.getMembers().entrySet()) {
                error(source, member.getValue(), "@Project local does not accept member '" + member.getKey() + "'");
                hasMembers = true;
            }
        }
        return hasMembers;
    }

    private static Key key(SourceUnit source, AnnotationNode annotation, ClassNode local) {
        Expression selector = annotation.getMember("from");
        if (selector != null) {
            Expression folded = transformInlineConstants(selector, ClassHelper.STRING_TYPE);
            if (!(folded instanceof ConstantExpression constant) || !BindingNames.NO_SELECTOR.equals(constant.getValue())) {
                error(source, selector, "RenderScript declarations require a static key");
                return null;
            }
        }
        String name = null;
        Expression suppliedName = annotation.getMember("value");
        if (suppliedName != null) {
            Expression folded = transformInlineConstants(suppliedName, ClassHelper.STRING_TYPE);
            if (!(folded instanceof ConstantExpression constant) || !(constant.getValue() instanceof String value)) {
                error(source, suppliedName, "Expected a qualified shared key name");
                return null;
            }
            if (!BindingNames.DEFAULT_NAME.equals(value)) {
                if (!RunKey.isQualifiedName(value)) {
                    error(source, suppliedName, "Expected a qualified shared key name");
                    return null;
                }
                name = value;
            }
        }

        ClassNode contract = local;
        Expression suppliedType = annotation.getMember("type");
        if (suppliedType != null) {
            if (!(suppliedType instanceof ClassExpression type)) {
                error(source, suppliedType, "Expected a shared contract class");
                return null;
            }
            if (!type.getType().equals(ClassHelper.make(Void.class))) contract = type.getType();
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
