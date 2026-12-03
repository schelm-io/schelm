// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript.fixtures;

import io.schelm.renderexec.*;
import io.schelm.renderplan.*;
import io.schelm.renderscript.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Executable counterpart of the documented Java-host example, compiled against real generated factories. */
public final class JavaRenderHost {
    public static ContributionLedger render(Path directory, SourceInput source) {
        TargetCatalog targets = new TargetCatalog(List.of(
            new TargetCatalog.Registration<>(Target.class,
                body -> Target.Create.With(body),
                target -> List.of(new ContributionContent(target.getValue(), "text/plain")))));
        var frontend = new GroovyScriptRenderer(JavaRenderHost.class.getClassLoader(), targets, List.of());
        var planner = new RenderPlanner(new RendererCatalog(List.of(
            new RendererCatalog.Registration("groovy-script", List.of(".render.groovy"), frontend))));
        return new RenderExecutor().execute(planner.discover(List.of(new InputRoot("checkout", directory))).prepare(),
            Map.of("model", source));
    }
}
