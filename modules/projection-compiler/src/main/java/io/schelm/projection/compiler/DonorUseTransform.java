// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler;

import io.schelm.projection.Canvas;
import io.schelm.projection.Donor;
import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.AnnotationNode;
import org.codehaus.groovy.ast.FieldNode;
import org.codehaus.groovy.classgen.AnnotationVisitor;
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
        // Direct markers are removed before Groovy's class-generation verifier sees them.
        var marker = (AnnotationNode) nodes[0];
        new AnnotationVisitor(source, source.getErrorCollector()).visit(marker);
        var directMarkers = field.getAnnotations(make(Donor.class));
        if (directMarkers.size() > 1 && directMarkers.getFirst() == marker) {
            addError("Cannot specify duplicate @Donor annotations on one field", directMarkers.get(1));
        }
        field.getAnnotations().remove(marker);
    }
}
