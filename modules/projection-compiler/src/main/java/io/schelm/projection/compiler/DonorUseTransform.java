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

/** Validates direct Donor usage and keeps the marker off emitted fields. */
@GroovyASTTransformation(phase = CompilePhase.INSTRUCTION_SELECTION)
public final class DonorUseTransform extends AbstractASTTransformation {
    @Override
    public void visit(ASTNode[] nodes, SourceUnit source) {
        init(nodes, source);
        if (!(nodes[1] instanceof FieldNode field)) return;
        if (field.getOwner().getAnnotations(make(Canvas.class)).isEmpty()) {
            addError("@Donor fields require a @Canvas class", nodes[0]);
            return;
        }
        // Canvas has consumed the direct marker. Leave meta-annotations available to downstream compilers.
        field.getAnnotations().remove(nodes[0]);
    }
}
