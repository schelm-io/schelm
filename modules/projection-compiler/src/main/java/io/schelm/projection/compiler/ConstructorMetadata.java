// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler;

import io.schelm.projection.CanvasConstructor;
import io.schelm.projection.ConstructorAnnotations;
import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.AnnotatedNode;
import org.codehaus.groovy.ast.AnnotationNode;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.ConstructorNode;
import org.codehaus.groovy.ast.expr.ClassExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.ListExpression;
import org.codehaus.groovy.ast.expr.PropertyExpression;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.SyntaxException;

import java.lang.annotation.Target;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.codehaus.groovy.ast.ClassHelper.make;

final class ConstructorMetadata {
    private final SourceUnit source;
    private final ConstructorNode constructor;
    private final Set<ClassNode> emitted = new HashSet<>(Set.of(make(CanvasConstructor.class)));
    private final Set<ClassNode> visited = new HashSet<>();
    private final Set<ClassNode> path = new LinkedHashSet<>();

    private ConstructorMetadata(SourceUnit source, ConstructorNode constructor) {
        this.source = source;
        this.constructor = constructor;
    }

    static void apply(SourceUnit source, ClassNode owner, ConstructorNode constructor) {
        var metadata = new ConstructorMetadata(source, constructor);
        metadata.collectRequests(owner, null);
        for (AnnotationNode applied : conventions(owner)) {
            metadata.visitConvention(applied.getClassNode().redirect(), applied);
        }
    }

    private void visitConvention(ClassNode type, AnnotationNode applied) {
        if (path.contains(type)) {
            if (reachesRequest(type, new HashSet<>())) {
                String cycle = path.stream().dropWhile(step -> !step.equals(type))
                        .map(ClassNode::getName).collect(Collectors.joining(" -> "));
                error("Cyclic Canvas constructor annotation composition: " + cycle + " -> " + type.getName(), applied);
            }
            return;
        }
        if (!visited.add(type)) return;

        path.add(type);
        collectRequests(type, applied);
        for (AnnotationNode meta : conventions(type)) {
            visitConvention(meta.getClassNode().redirect(), applied);
        }
        path.remove(type);
    }

    private static boolean reachesRequest(ClassNode type, Set<ClassNode> visited) {
        return visited.add(type) && (!type.getAnnotations(make(ConstructorAnnotations.class)).isEmpty()
                || type.getAnnotations().stream()
                        .anyMatch(meta -> reachesRequest(meta.getClassNode().redirect(), visited)));
    }

    private static List<AnnotationNode> conventions(AnnotatedNode node) {
        return node.getAnnotations().stream()
                .filter(annotation -> !annotation.getClassNode().equals(make(ConstructorAnnotations.class)))
                .sorted(Comparator.comparing(annotation -> annotation.getClassNode().getName()))
                .toList();
    }

    private void collectRequests(AnnotatedNode node, AnnotationNode applied) {
        for (AnnotationNode request : node.getAnnotations(make(ConstructorAnnotations.class))) {
            Expression value = request.getMember("value");
            if (value == null) continue;
            var selections = value instanceof ListExpression list ? list.getExpressions() : List.of(value);
            for (Expression selection : selections) {
                ASTNode site = applied == null ? request : applied;
                if (applied == null && selection != null) site = selection;
                if (selection instanceof ClassExpression literal) {
                    emit(literal.getType().redirect(), site);
                } else {
                    error("ConstructorAnnotations requires annotation class literals", site);
                }
            }
        }
    }

    private void emit(ClassNode type, ASTNode site) {
        if (!emitted.add(type)) return;
        if (!type.isAnnotationDefinition()) {
            error(type.getName() + " is not an annotation", site);
            return;
        }
        // Groovy also permits TYPE_USE annotations at a constructor. This facility adds
        // declaration metadata, so an explicit target list must include CONSTRUCTOR.
        var targets = type.getAnnotations(make(Target.class));
        if (!targets.isEmpty() && !allowsConstructor(targets.getFirst().getMember("value"))) {
            error("Annotation @" + type.getName() + " is not allowed on element CONSTRUCTOR", site);
            return;
        }
        for (var member : type.getMethods()) {
            if (member.isAbstract() && !member.hasAnnotationDefault()) {
                error("Constructor annotation @" + type.getName() + " requires a default for member '"
                        + member.getName() + "'", site);
                return;
            }
        }
        // Groovy applies the annotation's own retention policy.
        var annotation = new AnnotationNode(type);
        annotation.setSourcePosition(site);
        constructor.addAnnotation(annotation);
    }

    private static boolean allowsConstructor(Expression target) {
        if (target instanceof ListExpression list) {
            return list.getExpressions().stream().anyMatch(ConstructorMetadata::allowsConstructor);
        }
        return target instanceof PropertyExpression element && "CONSTRUCTOR".equals(element.getPropertyAsString());
    }

    private void error(String message, ASTNode site) {
        source.addErrorAndContinue(new SyntaxException(message, site));
    }
}
