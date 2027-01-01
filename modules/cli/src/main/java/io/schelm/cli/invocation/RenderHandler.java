// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import com.blackbuild.klum.cli.KlumCli;
import io.schelm.cli.GitOpsTarget;
import io.schelm.cli.RenderOutputPolicy;

import java.io.IOException;
import java.io.PrintWriter;

/** Renders the selected deployment or release and applies the requested output policy. */
public final class RenderHandler implements InvocationCli.Handler {
    @FunctionalInterface
    public interface Rendering {
        void render(GitOpsTarget target, String output, PrintWriter out, RenderOutputPolicy policy) throws IOException;
    }

    private final RenderInvocation request;
    private final Rendering renderer;
    private final RenderOutputPolicy output;

    public RenderHandler(RenderInvocation request, Rendering renderer, RenderOutputPolicy output) {
        this.request = request;
        this.renderer = renderer;
        this.output = output;
    }

    @Override
    public void execute(InvocationCli.Context context) throws IOException {
        KlumCli.checkCancellation();
        var invocationOutput = context.level() == DiagnosticLevel.ERROR ? output.withoutStatus() : output;
        renderer.render(GitOpsTarget.from(request), request.getOutput(), context.out(), invocationOutput);
    }
}
