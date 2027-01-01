// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.artifact.ArtifactChecks;
import io.schelm.artifact.ArtifactPublisher;
import io.schelm.distribution.PackageTransferException;
import io.schelm.distribution.PackageVerificationException;
import io.schelm.distribution.PackagedSchemas;
import io.schelm.runtime.ModelRenderFailure;
import java.io.IOException;
import io.schelm.distribution.CredentialFailure;
import java.util.*;
import java.util.concurrent.*;

/** Bounded traversal of owned phase wrappers and transparent invocation wrappers only. */
public record ExitClassification(ExitStatus status, Throwable diagnostic) {
    public static ExitClassification classify(Throwable failure) {
        List<Throwable> path = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = failure;
        while (current != null && path.size() < 16 && seen.add(current)) {
            path.add(current);
            if (!wrapper(current)) break;
            current = current.getCause();
        }
        // Publication is an outcome, stronger than the stage or an interrupted cause/cleanup.
        for (Throwable item : path)
            if (item instanceof ArtifactPublisher.FatalPublicationException fatal)
                return new ExitClassification(fatal.committed() ? ExitStatus.COMMITTED_CLEANUP : ExitStatus.PUBLICATION, fatal);
        for (Throwable item : path)
            if (item instanceof InterruptedException || item instanceof CancellationException)
                return new ExitClassification(ExitStatus.INTERRUPTED, firstOwned(path, item));
        for (Throwable item : path) {
            if (item instanceof io.schelm.runtime.DeclaredInputFailure input
                    && input.kind() == io.schelm.runtime.DeclaredInputFailure.Kind.SOURCE_ACCESS)
                return new ExitClassification(ExitStatus.INPUT, firstOwned(path, input));
            if (item instanceof CredentialFailure credential && credential.kind() != CredentialFailure.Kind.TRANSFER)
                return new ExitClassification(credential.kind() == CredentialFailure.Kind.CONFIGURATION ? ExitStatus.CONFIGURATION : ExitStatus.INPUT, firstOwned(path, credential));
            if (item instanceof PackageTransferException transfer)
                return new ExitClassification(switch (transfer.kind()) {
                    case LOCAL_INPUT -> ExitStatus.INPUT;
                    case ARCHIVE_LIMIT -> ExitStatus.PACKAGE;
                    case TLS -> ExitStatus.REMOTE;
                    case HTTP_RESPONSE -> transfer.httpStatus() == 408 || transfer.httpStatus() == 429
                            || (transfer.httpStatus() >= 500 && transfer.httpStatus() <= 599) ? ExitStatus.TEMPORARY : ExitStatus.REMOTE;
                    case TIMEOUT, CONNECTION, BODY -> ExitStatus.TEMPORARY;
                    case INTERRUPTED -> ExitStatus.INTERRUPTED;
                }, firstOwned(path, failure));
            if (item instanceof ArtifactChecks.CheckFailure)
                return new ExitClassification(ExitStatus.CHECK, firstOwned(path, item));
        }
        for (Throwable item : path) {
            if (item instanceof OperationFailure operation) {
                Throwable cause = path.getLast();
                ExitStatus status = switch (operation.stage()) {
                    case DESCRIPTOR -> cause instanceof java.nio.file.NoSuchFileException
                            || path.stream().anyMatch(fact -> fact instanceof DescriptorProblem problem && problem.unavailable())
                            ? ExitStatus.INPUT : ExitStatus.CONFIGURATION;
                    case MODEL_SOURCES, RENDER_INPUTS -> ExitStatus.INPUT;
                    case RELEASE_AGGREGATION -> ExitStatus.RENDER;
                    case OUTPUT_PROTECTION -> cause instanceof IOException ? ExitStatus.OUTPUT : ExitStatus.CONFIGURATION;
                    case OUTPUT_PREPARATION -> ExitStatus.OUTPUT;
                    case OUTPUT -> cause instanceof IOException ? ExitStatus.OUTPUT : ExitStatus.RENDER;
                    case RESOLUTION, LOCK -> cause instanceof java.util.zip.ZipException ? ExitStatus.PACKAGE
                            : cause instanceof IOException ? ExitStatus.OUTPUT : ExitStatus.PACKAGE;
                    case AUTHORING_SCHEMA -> ExitStatus.PACKAGE;
                    case PROMOTION -> cause instanceof java.nio.file.InvalidPathException ? ExitStatus.CONFIGURATION
                            : cause instanceof java.util.zip.ZipException ? ExitStatus.PACKAGE
                            : cause instanceof io.schelm.packaging.PackagePromoter.InputFailure ? ExitStatus.INPUT
                            : cause instanceof IOException ? ExitStatus.OUTPUT : ExitStatus.PACKAGE;
                };
                return new ExitClassification(status, operation);
            }
            if (item instanceof ModelRenderFailure model)
                return new ExitClassification(switch (model.stage()) {
                    case PACKAGE_LOADING -> ExitStatus.PACKAGE;
                    case RENDERING -> ExitStatus.RENDER;
                    // Authored code can throw filesystem exceptions too; only an owned source boundary establishes INPUT.
                    default -> ExitStatus.MODEL;
                }, model);
            if (item instanceof io.schelm.renderexec.RenderExecutionException
                    || item instanceof io.schelm.renderplan.RenderPlanException
                    || item instanceof io.schelm.postprocess.RenderPipeline.ProcessingFailure
                    || item instanceof io.schelm.renderscript.PackageScriptFailure)
                return new ExitClassification(ExitStatus.RENDER, item);
            if (item instanceof PackagedSchemas.SchemaProblem || item instanceof PackageVerificationException)
                return new ExitClassification(ExitStatus.PACKAGE, item);
        }
        return new ExitClassification(ExitStatus.INTERNAL, firstOwned(path, failure));
    }

    private static Throwable firstOwned(List<Throwable> path, Throwable fallback) {
        return path.stream().filter(item -> item instanceof OperationFailure || item instanceof ModelRenderFailure)
                .findFirst().orElse(fallback);
    }

    private static boolean wrapper(Throwable item) {
        return item instanceof InterruptedException || item instanceof CancellationException
                || item instanceof io.schelm.renderexec.RenderExecutionException
                || item instanceof io.schelm.renderplan.RenderPlanException
                || item instanceof io.schelm.postprocess.RenderPipeline.ProcessingFailure
                || item instanceof io.schelm.renderscript.PackageScriptFailure
                || item instanceof CredentialFailure || item instanceof OperationFailure || item instanceof DescriptorProblem
                || item instanceof ReleaseRenderFailure
                || item instanceof CheckoutSelection.NeighborPublicationProblem
                || item instanceof ModelRenderFailure || item instanceof io.schelm.runtime.DeclaredInputFailure
                || item instanceof PackageVerificationException
                || item instanceof java.lang.reflect.InvocationTargetException
                || item instanceof org.codehaus.groovy.runtime.InvokerInvocationException
                || item instanceof ExecutionException || item instanceof CompletionException;
    }
}
