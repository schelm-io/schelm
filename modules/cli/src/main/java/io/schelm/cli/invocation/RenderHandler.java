// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import com.blackbuild.klum.cli.KlumCli;
import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.cli.RenderOutputPolicy;

import java.io.File;
import java.io.IOException;
import java.util.function.BiFunction;

/** Renders the selected Environment and applies the requested output policy. */
public final class RenderHandler implements InvocationCli.Handler {
    @FunctionalInterface
    public interface Rendering {
        void render(File checkout, String deployment, String environment, String output,
                    java.io.PrintWriter out, RenderOutputPolicy policy) throws IOException;
    }

    private final RenderInvocation request;
    private final Rendering renderer;
    private final RenderOutputPolicy output;

    public RenderHandler(RenderInvocation request, BiFunction<File, String, ArtifactSnapshot> renderer,
                         RenderOutputPolicy output) {
        this(request, output, (checkout, deployment, environment, destination, out, policy) ->
                policy.execute(checkout, environment, destination, out, renderer));
    }

    public static RenderHandler selectedDeployment(RenderInvocation request, Rendering renderer, RenderOutputPolicy output) {
        return new RenderHandler(request, output, renderer);
    }

    private RenderHandler(RenderInvocation request, RenderOutputPolicy output, Rendering renderer) {
        this.request = request;
        this.renderer = renderer;
        this.output = output;
    }

    @Override
    public void execute(InvocationCli.Context context) throws IOException {
        KlumCli.checkCancellation();
        renderer.render(new File(request.getCheckout()), request.getDeployment(), request.getEnvironment(),
                request.getOutput(), context.out(), output);
    }
}
