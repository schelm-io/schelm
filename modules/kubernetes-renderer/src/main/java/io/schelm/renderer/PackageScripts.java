// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import io.schelm.renderexec.*;
import io.schelm.renderplan.*;
import io.schelm.renderscript.*;
import java.io.IOException;
import java.util.*;

/** Execute the explicitly declared Package Scripts. Artifact and check policy belongs to the caller. */
public final class PackageScripts {
    private PackageScripts() {}
    public static ContributionLedger execute(PackageRenderContext context, TargetCatalog targets, Map<String, Object> binding) {
        Objects.requireNonNull(context.classLoader(), "runtime package ClassLoader");
        try {
            var inputs = PackageScriptInputs.open(context);
            var frontend = new GroovyScriptRenderer(context.classLoader(), targets, inputs.helpers());
            var catalog = new RendererCatalog(List.of(new RendererCatalog.Registration(
                    "package-groovy", List.of(".render.groovy"), frontend)));
            var root = new InputRoot(inputs.rootId(), inputs.directory());
            var prepared = new RenderPlanner(catalog).plan(inputs.entries().stream()
                    .map(entry -> new SourceSelection(root, entry, "package-groovy")).toList()).prepare();
            var preparation = context.preparationResult();
            return new RenderExecutor().execute(prepared, binding, null,
                    preparation == null ? null : preparation.values());
        } catch (IOException | RuntimeException failure) {
            String selection = "package " + context.packageSource() + ", renderer " + (context.rendererArtifact() == null ? "built-in Script" : context.rendererArtifact())
                    + (context.inputDirectory() == null ? ", packaged inputs" : ", override directory " + context.inputDirectory());
            throw new PackageScriptFailure(selection, failure);
        }
    }
}
