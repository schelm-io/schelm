// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler;

import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.CodeVisitorSupport;
import org.codehaus.groovy.ast.FieldNode;
import org.codehaus.groovy.ast.expr.AttributeExpression;
import org.codehaus.groovy.ast.expr.BinaryExpression;
import org.codehaus.groovy.ast.expr.DeclarationExpression;
import org.codehaus.groovy.ast.expr.FieldExpression;
import org.codehaus.groovy.ast.expr.MethodCallExpression;
import org.codehaus.groovy.ast.expr.PostfixExpression;
import org.codehaus.groovy.ast.expr.PrefixExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.SyntaxException;
import org.codehaus.groovy.syntax.Types;

/** Trial checks on resolved selector expressions, without interpreting closure behavior. */
final class ClosureSelectorGuard extends CodeVisitorSupport {
    private final SourceUnit source;

    ClosureSelectorGuard(SourceUnit source) {
        this.source = source;
    }

    @Override
    public void visitVariableExpression(VariableExpression expression) {
        if (expression.isThisExpression() || expression.isSuperExpression()
                || expression.getAccessedVariable() instanceof FieldNode field && !field.isStatic()) {
            reject("Selector closure must read projection inputs through declared donors", expression);
        }
    }

    @Override
    public void visitFieldExpression(FieldExpression expression) {
        if (!expression.getField().isStatic()) {
            reject("Selector closure must read projection inputs through declared donors", expression);
        }
    }

    @Override
    public void visitAttributeExpression(AttributeExpression expression) {
        reject("Selector must access donor values through properties or methods", expression);
    }

    @Override
    public void visitMethodCallExpression(MethodCallExpression expression) {
        if (expression.isImplicitThis()) {
            reject("Selector method call requires an explicit receiver", expression);
            return;
        }
        super.visitMethodCallExpression(expression);
    }

    @Override
    public void visitBinaryExpression(BinaryExpression expression) {
        if (!(expression instanceof DeclarationExpression) && Types.isAssignment(expression.getOperation().getType())) {
            reject("Selector expression cannot assign or update a value directly", expression);
            return;
        }
        super.visitBinaryExpression(expression);
    }

    @Override
    public void visitPrefixExpression(PrefixExpression expression) {
        reject("Selector expression cannot assign or update a value directly", expression);
    }

    @Override
    public void visitPostfixExpression(PostfixExpression expression) {
        reject("Selector expression cannot assign or update a value directly", expression);
    }

    private void reject(String message, ASTNode position) {
        source.addErrorAndContinue(new SyntaxException(message, position));
    }
}
