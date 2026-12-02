// SPDX-License-Identifier: Apache-2.0
import io.schelm.artifact.Artifact;
import io.schelm.artifact.ArtifactChecks;
import io.schelm.artifact.ArtifactPublisher;
import io.schelm.artifact.ArtifactSnapshot;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/** Compiled and run with only API/runtime JARs and the JDK; no Groovy, CLI or target libraries. */
public class PublisherConsumer {
    public static void main(String[] args) throws Exception {
        try {
            Class.forName("groovy.lang.GroovyObject");
            throw new AssertionError("Consumer classpath unexpectedly contains Groovy");
        } catch (ClassNotFoundException expected) { }
        Path temporary = Files.createTempDirectory("schelm-java-publisher-");
        try {
            Path output = temporary.resolve("output");
            var snapshot = new ArtifactSnapshot(List.of(
                    new Artifact("nested/message.txt", "text/plain", "Grüße 🌍\r\n", List.of()),
                    new Artifact("values.json", "application/json", "{\"value\":42}", List.of())), java.util.List.of());
            ArtifactChecks.Check<String> textCheck = (value, expected) ->
                    value.artifacts().getFirst().content().equals(expected) ? List.of() : List.of(
                            new ArtifactChecks.Finding(ArtifactChecks.Status.VIOLATION, "TEXT_MISMATCH",
                                    "Finished text did not match explicit input", List.of(), null));
            var request = new ArtifactChecks.Request<>(textCheck, "Grüße 🌍\r\n");
            Files.writeString(temporary.resolve("input.txt"), "before");
            var origin = new io.schelm.renderexec.ContributionLedger.Origin(
                    new io.schelm.renderplan.SourceIdentity(
                            new io.schelm.renderplan.InputRoot("consumer", temporary),
                            "input.txt", temporary.resolve("input.txt").toUri()), "literal", 0, 0, "Literal", 0);
            var rendered = new io.schelm.renderer.RenderOutput(
                    new io.schelm.renderexec.ContributionLedger(List.of(
                            new io.schelm.renderexec.ContributionLedger.Contribution(
                                    new io.schelm.renderexec.ContributionContent(Files.readString(temporary.resolve("input.txt")), "text/plain"), origin)), List.of()),
                    List.of(io.schelm.artifact.ArtifactFinalizer.Assignment.single(0, "text.txt")), List.of(request));
            var changed = io.schelm.postprocess.RenderPipeline.finish(rendered, List.of(
                    new io.schelm.postprocess.ContributionProcessor.Step("ops.text", (content, actualOrigin) ->
                            new io.schelm.renderexec.ContributionContent("Grüße 🌍\r\n", "text/plain"))), List.of());
            if (changed.transformations().size() != 1 || changed.transformations().getFirst().origin() != origin)
                throw new AssertionError("Generic transformation lost actual origin");
            var publisher = new ArtifactPublisher(output);
            publisher.publish(snapshot, List.of(request));
            for (Artifact artifact : snapshot.artifacts())
                if (!java.util.Arrays.equals(Files.readAllBytes(output.resolve(artifact.path())),
                        artifact.content().getBytes(StandardCharsets.UTF_8))) throw new AssertionError("Changed text bytes");
            try {
                new ArtifactPublisher(output).publish(snapshot, List.of(new ArtifactChecks.Request<>(textCheck, "rejected")));
                throw new AssertionError("Rejected content was published");
            } catch (ArtifactChecks.CheckFailure expected) { }
            new ArtifactPublisher(output).publish(new ArtifactSnapshot(List.of(), java.util.List.of()), List.of());
            try (var entries = Files.list(output)) {
                if (entries.count() != 0) throw new AssertionError("Output was not empty");
            }
            System.out.println("JDK-only finished-artifact publisher and explicit text checker passed");
        } finally {
            try (var paths = Files.walk(temporary)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
