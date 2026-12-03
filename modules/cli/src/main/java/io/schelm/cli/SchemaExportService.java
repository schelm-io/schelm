// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.artifact.ArtifactPublisher;
import io.schelm.distribution.PackageResolver;
import io.schelm.distribution.PackagedSchemas;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Callable schema export orchestration, independent of invocation Models and Picocli. */
public final class SchemaExportService {
    public void export(Path checkout, String repository, PackageResolver.Selection application,
                       PackageResolver.Selection operator, List<String> authoredPaths) throws IOException {
        Path output = checkout.toAbsolutePath().normalize().resolve("schemas");
        try {
            RenderOutputPolicy.protectCheckout(checkout, output);
            var paths = ArtifactPublisher.publicationPaths(output);
            for (String input : authoredPaths) {
                Path source = RenderOutputPolicy.resolvedPath(checkout.resolve(input));
                for (Path affected : List.of(paths.destination(), paths.staging(), paths.backup())) {
                    Path selected = RenderOutputPolicy.resolvedPath(affected);
                    if (source.startsWith(selected) || selected.startsWith(source))
                        throw new IllegalArgumentException("Schema output overlaps authored Model or render inputs");
                }
            }
        } catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.OUTPUT_PROTECTION, failure); }
        PackageResolver.Resolved resolved;
        try { resolved = PackageResolver.cached(checkout, repository, application, operator); }
        catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.LOCK, failure); }
        var snapshot = PackagedSchemas.extract(resolved, Map.of("io.schelm.cli.GitOpsDescriptor.schema.json",
                PackagedSchemas.trusted(SchemaExportService.class, "io.schelm.cli.GitOpsDescriptor.schema.json")));
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException("Schema export interrupted");
        ArtifactPublisher publisher;
        try { publisher = new ArtifactPublisher(output); }
        catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.OUTPUT_PREPARATION, failure); }
        try { publisher.publish(snapshot, List.of()); }
        catch (ArtifactPublisher.FatalPublicationException failure) { throw failure; }
        catch (Exception failure) { throw new OperationFailure(OperationFailure.Stage.OUTPUT, failure); }
    }
}
