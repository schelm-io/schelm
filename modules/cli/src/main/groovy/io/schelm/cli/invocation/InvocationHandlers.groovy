// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation

import io.schelm.artifact.ArtifactSnapshot
import io.schelm.cli.RenderOutputPolicy
import java.util.function.BiFunction
import java.util.function.Consumer

/** Explicit constructor bindings; Models and parser metadata own no dependencies. */
final class ResolveHandler implements InvocationCli.Handler<ResolveInvocation> {
    private final Consumer<File> resolver

    ResolveHandler(Consumer<File> resolver) { this.resolver = resolver }

    void execute(ResolveInvocation request, InvocationCli.Context context) {
        InvocationCli.checkCancellation()
        File checkout = new File(request.checkout)
        resolver.accept(checkout)
        if (context.level != DiagnosticLevel.ERROR)
            org.slf4j.LoggerFactory.getLogger(ResolveHandler).info('Verified Package products and schelm.lock; local sources checked, HTTP sources may use pinned cache')
    }
}

final class SchemasHandler implements InvocationCli.Handler<SchemasInvocation> {
    // A Java Consumer proxy would wrap the publisher's checked fatal exception.
    private final Closure<Void> exporter
    SchemasHandler(Closure<Void> exporter) { this.exporter = exporter }
    void execute(SchemasInvocation request, InvocationCli.Context context) {
        InvocationCli.checkCancellation()
        exporter.call(new File(request.checkout))
        if (context.level != DiagnosticLevel.ERROR)
            org.slf4j.LoggerFactory.getLogger(SchemasHandler).info('Exported packaged authoring resources to checkout schemas directory')
    }
}

final class RenderHandler implements InvocationCli.Handler<RenderInvocation> {
    private final BiFunction<File, String, ArtifactSnapshot> renderer
    private final RenderOutputPolicy output

    RenderHandler(BiFunction<File, String, ArtifactSnapshot> renderer, RenderOutputPolicy output) {
        this.renderer = renderer
        this.output = output
    }

    void execute(RenderInvocation request, InvocationCli.Context context) {
        InvocationCli.checkCancellation()
        output.execute(new File(request.checkout), request.environment, request.output, context.out, renderer)
    }
}

final class PromoteHandler implements InvocationCli.Handler<PromoteInvocation> {
    private final io.schelm.cli.PromotionService service
    PromoteHandler(io.schelm.cli.PromotionService service) { this.service = service }
    void execute(PromoteInvocation request, InvocationCli.Context context) {
        InvocationCli.checkCancellation()
        service.execute(request.source, request.targetVersion, request.output, context.out)
    }
}
