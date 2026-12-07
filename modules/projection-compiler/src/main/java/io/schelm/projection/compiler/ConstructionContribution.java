// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler;

import io.schelm.projection.Contribute;
import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.FieldNode;
import org.codehaus.groovy.ast.MethodNode;
import org.codehaus.groovy.ast.expr.BinaryExpression;
import org.codehaus.groovy.ast.expr.DeclarationExpression;
import org.codehaus.groovy.ast.expr.EmptyExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.ast.stmt.BlockStatement;
import org.codehaus.groovy.ast.stmt.ExpressionStatement;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.SyntaxException;
import org.codehaus.groovy.syntax.Types;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.codehaus.groovy.ast.ClassHelper.make;
import static org.codehaus.groovy.ast.tools.GeneralUtils.fieldX;
import static org.codehaus.groovy.ast.tools.GeneralUtils.varX;

final class ConstructionContribution {
    private final SourceUnit source;
    private final ClassNode owner;
    private final BlockStatement constructor;
    private final Set<FieldNode> slots;
    private final Set<FieldNode> initialized;
    private final List<BinaryExpression> assignments;
    private final Map<String, VariableExpression> locals = new HashMap<>();

    private ConstructionContribution(SourceUnit source, ClassNode owner, BlockStatement constructor,
                             Set<FieldNode> slots, Set<FieldNode> initialized, List<BinaryExpression> assignments) {
        this.source = source;
        this.owner = owner;
        this.constructor = constructor;
        this.slots = slots;
        this.initialized = initialized;
        this.assignments = assignments;
    }

    static void append(SourceUnit source, ClassNode owner, BlockStatement constructor,
                       Set<FieldNode> slots, Set<FieldNode> initialized, List<BinaryExpression> assignments) {
        var contributions = owner.getMethods().stream()
                .filter(method -> method.getDeclaringClass().equals(owner)
                        && !method.getAnnotations(make(Contribute.class)).isEmpty()).toList();
        if (contributions.isEmpty() && slots.isEmpty()) return;
        var lowering = new ConstructionContribution(source, owner, constructor, slots, initialized, assignments);
        if (contributions.size() != 1) {
            lowering.error("CONTRIBUTED fields require exactly one @Contribute method", owner);
            return;
        }
        lowering.lower(contributions.getFirst());
    }

    private void lower(MethodNode contribution) {
        if (!contribution.isPrivate() || contribution.isStatic() || !contribution.isVoidMethod() || contribution.getParameters().length != 0
                || !(contribution.getCode() instanceof BlockStatement block)) {
            error("@Contribute must be a private instance void method without parameters", contribution);
            return;
        }
        if (slots.isEmpty()) {
            error("@Contribute requires at least one CONTRIBUTED field", contribution);
            return;
        }
        for (var statement : block.getStatements()) {
            if (statement instanceof ExpressionStatement expression
                    && expression.getExpression() instanceof BinaryExpression operation
                    && operation.getOperation().getType() == Types.ASSIGN
                    && operation.getLeftExpression() instanceof VariableExpression name) {
                if (operation instanceof DeclarationExpression) {
                    declareLocal(name, operation);
                } else {
                    assignSlot(name, operation);
                }
            } else {
                error("Contribution requires straight-line typed local declarations or direct CONTRIBUTED assignments", statement);
            }
        }
        slots.stream().filter(field -> !initialized.contains(field)).forEach(field ->
                error("Contribution did not initialize CONTRIBUTED field " + field.getName(), field));
        owner.removeMethod(contribution);
    }

    private void declareLocal(VariableExpression name, BinaryExpression operation) {
        String localName = name.getName();
        if (name.isDynamicTyped() || operation.getRightExpression() instanceof EmptyExpression
                || owner.getField(localName) != null || locals.containsKey(localName)) {
            error("Contribution local must be typed, initialized and have a distinct name", name);
            return;
        }
        Expression value = bind(operation.getRightExpression());
        if (value == null) return;
        var local = new VariableExpression(localName, name.getOriginType());
        local.setAccessedVariable(local);
        local.setSourcePosition(name);
        locals.put(localName, local);
        constructor.getVariableScope().putDeclaredVariable(local);
        var declaration = new DeclarationExpression(local, operation.getOperation(), value);
        declaration.setSourcePosition(operation);
        appendStatement(declaration);
    }

    private void assignSlot(VariableExpression name, BinaryExpression operation) {
        FieldNode field = owner.getDeclaredField(name.getName());
        if (!slots.contains(field)) {
            error("Contribution may assign only CONTRIBUTED fields: " + name.getName(), name);
            return;
        }
        if (initialized.contains(field)) {
            error("Contribution initializes CONTRIBUTED field " + name.getName() + " more than once", name);
            return;
        }
        Expression value = bind(operation.getRightExpression());
        if (value == null) return;
        var assignment = new BinaryExpression(fieldX(field), operation.getOperation(), value);
        assignment.setSourcePosition(operation);
        appendStatement(assignment);
        assignments.add(assignment);
        initialized.add(field);
    }

    private void appendStatement(BinaryExpression expression) {
        var statement = new ExpressionStatement(expression);
        statement.setSourcePosition(expression);
        constructor.addStatement(statement);
    }

    private Expression bind(Expression value) {
        return ComputedSelector.bind(source, value, variable -> {
            String name = variable.getName();
            VariableExpression local = locals.get(name);
            if (local != null) return varX(local);
            FieldNode field = owner.getDeclaredField(name);
            if (initialized.contains(field)) return fieldX(field);
            if (slots.contains(field)) {
                error("Contribution reads CONTRIBUTED field " + name + " before initialization", variable);
            } else {
                error("Contribution may read only initialized managed fields or typed locals: " + name, variable);
            }
            return null;
        });
    }

    private void error(String message, ASTNode position) {
        source.addErrorAndContinue(new SyntaxException(message, position));
    }
}
