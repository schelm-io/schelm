// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler;

import org.codehaus.groovy.ast.ClassCodeExpressionTransformer;
import org.codehaus.groovy.ast.Parameter;
import org.codehaus.groovy.ast.expr.AttributeExpression;
import org.codehaus.groovy.ast.expr.BinaryExpression;
import org.codehaus.groovy.ast.expr.ClosureExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.MethodCallExpression;
import org.codehaus.groovy.ast.expr.PostfixExpression;
import org.codehaus.groovy.ast.expr.PrefixExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.SyntaxException;
import org.codehaus.groovy.syntax.Types;

import java.util.Map;
import java.util.function.Function;

import static org.codehaus.groovy.ast.tools.GeneralUtils.varX;

final class ComputedSelector extends ClassCodeExpressionTransformer {
    private final SourceUnit source;
    private final Function<VariableExpression, Expression> resolve;
    private boolean invalid;
    private boolean allowClosures;

    private ComputedSelector(SourceUnit source, Function<VariableExpression, Expression> resolve) {
        this.source = source;
        this.resolve = resolve;
    }

    static Expression bind(SourceUnit source, Expression expression, Map<String, Parameter> donors) {
        return bind(source, expression, donors, false);
    }

    static Expression bind(SourceUnit source, Expression expression, Map<String, Parameter> donors, boolean allowClosures) {
        var binder = new ComputedSelector(source, variable -> {
            Parameter donor = donors.get(variable.getName());
            if (donor != null) return varX(donor);
            source.addErrorAndContinue(new SyntaxException(
                    "Selector variable must name a declared donor: " + variable.getName(), variable));
            return null;
        });
        binder.allowClosures = allowClosures;
        Expression bound = binder.transform(expression);
        return binder.invalid ? null : bound;
    }

    static Expression bind(SourceUnit source, Expression expression, Function<VariableExpression, Expression> resolve) {
        var binder = new ComputedSelector(source, resolve);
        Expression bound = binder.transform(expression);
        return binder.invalid ? null : bound;
    }

    @Override
    protected SourceUnit getSourceUnit() {
        return source;
    }

    @Override
    public Expression transform(Expression expression) {
        if (expression instanceof VariableExpression variable) {
            Expression bound = resolve.apply(variable);
            if (bound == null) {
                invalid = true;
                return expression;
            }
            bound.setSourcePosition(variable);
            return bound;
        }
        if (expression instanceof AttributeExpression) {
            return reject("Selector must access donor values through properties or methods", expression);
        }
        if (expression instanceof ClosureExpression) {
            if (allowClosures) return expression;
            return reject("Nested closures are outside the computed selector spike", expression);
        }
        if (expression instanceof MethodCallExpression method && method.isImplicitThis()) {
            return reject("Selector method call requires an explicit receiver", expression);
        }
        if ((expression instanceof BinaryExpression binary && Types.isAssignment(binary.getOperation().getType()))
                || expression instanceof PrefixExpression || expression instanceof PostfixExpression) {
            return reject("Selector expression cannot assign or update a value directly", expression);
        }
        return super.transform(expression);
    }

    private Expression reject(String message, Expression expression) {
        invalid = true;
        source.addErrorAndContinue(new SyntaxException(message, expression));
        return expression;
    }
}
