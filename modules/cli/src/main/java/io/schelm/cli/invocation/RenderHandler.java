// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import io.schelm.artifact.ArtifactSnapshot;
import io.schelm.cli.RenderOutputPolicy;

import java.io.File;
import java.io.IOException;
import java.util.function.BiFunction;

/** Renders the selected Environment and applies the requested output policy. */
public final class RenderHandler implements InvocationCli.Handler {
    private final RenderInvocation request;
    private final BiFunction<File, String, ArtifactSnapshot> renderer;
    private final RenderOutputPolicy output;

    public RenderHandler(RenderInvocation request, BiFunction<File, String, ArtifactSnapshot> renderer,
                         RenderOutputPolicy output) {
        this.request = request;
        this.renderer = renderer;
        this.output = output;
    }

    @Override
    public void execute(InvocationCli.Context context) throws IOException {
        InvocationCli.checkCancellation();
        output.execute(new File(request.getCheckout()), request.getEnvironment(), request.getOutput(), context.out(), renderer);
    }
}
