// SPDX-License-Identifier: Apache-2.0
import io.schelm.api.Application;
import io.schelm.api.Domain;
import io.schelm.api.DomainProvider;
import io.schelm.api.Kafka;
import io.schelm.api.Environment;
import io.schelm.api.EnvironmentProvider;
import io.schelm.api.PackageMetadata;
import io.schelm.renderer.ApplicationPackageRenderer;
import io.schelm.renderer.PackageRenderContext;
import io.schelm.artifact.*;
import io.schelm.renderer.RenderOutput;
import io.schelm.renderexec.*;
import java.util.List;

import java.io.File;
import java.util.Map;

public class ApiRendererConsumer implements ApplicationPackageRenderer {
    @Override
    public RenderOutput render(PackageMetadata metadata, Environment environment, Application application, PackageRenderContext context) {
        var directory = java.nio.file.Path.of("src/main/java");
        var source = new io.schelm.renderplan.SourceIdentity(
                new io.schelm.renderplan.InputRoot("fixture", directory),
                "ApiRendererConsumer.java", directory.resolve("ApiRendererConsumer.java").toUri());
        var origin = new ContributionLedger.Origin(source, "java-fixture", 0, 0, "ApiRendererConsumer", 0);
        var ledger = new ContributionLedger(List.of(new ContributionLedger.Contribution(
                new ContributionContent("rendered", "text/plain"), origin)), List.of());
        return new RenderOutput(ledger, List.of(ArtifactFinalizer.Assignment.single(0, "result.txt")), List.of());
    }

    // Compiled against the independently resolved API JAR, with no source substitution.
    public static void verifyDomains(DomainProvider provider, Kafka expected) {
        Map<String, Kafka> kafka = provider.getAllDomains(Kafka.class);
        if (!kafka.keySet().equals(java.util.Set.of("supplier/messaging", "supplier/alias"))
                || kafka.get("supplier/messaging") != expected || kafka.get("supplier/alias") != expected
                || provider.getAllDomains(Domain.class).size() != 2) {
            throw new AssertionError("Published typed Provider query lost exposure or identity");
        }
    }

    public static void main(String[] args) {
        ApplicationPackageRenderer renderer = new ApiRendererConsumer();
        if (!"rendered".equals(renderer.render(null, null, null, null).ledger().contributions().getFirst().output().content())) {
            throw new AssertionError("Renderer contract invocation failed");
        }
        System.out.println("API-only Java consumer passed");
    }
}
