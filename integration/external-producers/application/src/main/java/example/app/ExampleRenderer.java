// SPDX-License-Identifier: Apache-2.0
package example.app;

import io.schelm.api.*;
import io.schelm.renderer.*;
import io.schelm.renderexec.*;
import io.schelm.renderplan.*;
import io.schelm.artifact.ArtifactFinalizer;
import example.supplier.Messages;
import groovy.lang.Binding;
import groovy.lang.GroovyObject;
import groovy.lang.GroovyShell;
import java.util.List;
import java.util.Map;

/** Ordinary orchestration in Java; authoritative render text stays outside component JARs. */
public final class ExampleRenderer implements ApplicationPackageRenderer {
    @Override public RenderOutput render(PackageMetadata metadata, Environment environment, Application application, PackageRenderContext context) {
        if (((GroovyObject) application).getMetaClass().hasProperty(application, "environment") != null)
            throw new IllegalStateException("Application must be independent of the selected Operations Environment");
        var platform = PlatformFacts.class.cast(environment.getFacts().get("platform"));
        var binding = new Binding(new java.util.HashMap<>(Map.of("app", application, "platform", platform, "supplier", Messages.text())));
        var shell = new GroovyShell(context.classLoader(), binding);
        var script = context.packageScripts().resolve("main.render.groovy").toFile();
        try {
            shell.getClassLoader().parseClass(context.packageScripts().resolve("SupplierPrefix.groovy").toFile());
            binding.setVariable("prefix", shell.evaluate(context.packageScripts().resolve("prefix.groovy").toFile()));
            String yaml = shell.evaluate(script).toString();
            var source = new SourceIdentity(new InputRoot("package-text", context.packageScripts()), "main.render.groovy", script.toURI());
            var origin = new ContributionLedger.Origin(source, getClass().getName(), 0, 0, getClass().getName(), 0);
            return new RenderOutput(new ContributionLedger(List.of(new ContributionLedger.Contribution(
                new ContributionContent(yaml, "application/yaml"), origin)), List.of()),
                List.of(ArtifactFinalizer.Assignment.single(0, "application.yaml")), List.of());
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }
}
