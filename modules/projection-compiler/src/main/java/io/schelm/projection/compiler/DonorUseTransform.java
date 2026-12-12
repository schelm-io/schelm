// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler;

import io.schelm.projection.Canvas;
import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.FieldNode;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.transform.AbstractASTTransformation;
import org.codehaus.groovy.transform.GroovyASTTransformation;

import static org.codehaus.groovy.ast.ClassHelper.make;

/** Validates direct field usage even when there is no Canvas transform. */
@GroovyASTTransformation(phase = CompilePhase.INSTRUCTION_SELECTION)
public final class DonorUseTransform extends AbstractASTTransformation {
    @Override
    public void visit(ASTNode[] nodes, SourceUnit source) {
        init(nodes, source);
        if (nodes[1] instanceof FieldNode field && field.getOwner().getAnnotations(make(Canvas.class)).isEmpty()) {
            addError("@Donor fields require a @Canvas class", nodes[0]);
        }
    }
}
