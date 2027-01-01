// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.artifact.ArtifactPublisher;
import io.schelm.artifact.ArtifactChecks;
import io.schelm.artifact.ArtifactPath;
import io.schelm.renderexec.PreparedProvisionFailure;
import io.schelm.renderexec.RenderExecutionException;
import io.schelm.renderplan.RenderPlanException;
import io.schelm.postprocess.RenderPipeline;
import io.schelm.runtime.ModelRenderFailure;
import io.schelm.runtime.PreparationInputFailure;
import io.schelm.distribution.PackageVerificationException;
import io.schelm.targets.yaml.KubernetesDuplicateCheck.DuplicateIdentity;
import io.schelm.targets.yaml.KubernetesDuplicateCheck.FallbackNamespaces;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** Controlled ordinary summaries; explicitly enabled technical diagnostics use the original JVM trace. */
public final class FailureDiagnostic {
    private FailureDiagnostic() {}
    private static final Set<String> CHECK_CODES = Set.of("MISSING_IDENTITY", "MISSING_NAMESPACE", "DUPLICATE_RESOURCE",
            "DESTINATION_CONFLICT", "INVALID_YAML", "INVALID_IDENTITY");
    private static final Set<String> RELEASE_CHECK_CODES = Set.of("RELEASE_ROOT_CONFLICT", "TARGET_AUTHORITY",
            "CONFLICTING_DEFAULT_NAMESPACE", "CONFLICTING_SCOPE");
    public static int report(Throwable failure, PrintWriter err, boolean stacktrace) {
        var classification = ExitClassification.classify(failure);
        Throwable original = failure;
        failure = classification.diagnostic();
        var release = original instanceof ReleaseRenderFailure context ? context : null;
        int status = classification.status().code();
        String summary = "Unexpected operation failure; inspect the callable cause with the Package maintainer";
        if (failure instanceof ArtifactPublisher.FatalPublicationException fatal) {
            summary = fatal.committed()
                    ? "Fatal directory publication failure during backup cleanup; new destination is complete; backup remains"
                    : "Fatal directory publication failure during directory promotion; destination may be absent; complete staging and old backup may remain";
            summary += " [" + fatal.phase().name() + "]";
            summary += ". Inspect destination, staging and backup before retrying; no rollback attempted";
        } else if (classification.status() == ExitStatus.INTERRUPTED) {
            summary = "Invocation interrupted; inspect publication state before retrying";
        } else if (failure instanceof io.schelm.distribution.CredentialFailure credential) {
            summary = credential.getMessage(); // Final owned type; fixed facts only.
        } else if (failure instanceof OperationFailure operation) {
            summary = operation.stage().advice;
            if (operation.stage() == OperationFailure.Stage.PROMOTION) {
                if (classification.status() == ExitStatus.CONFIGURATION)
                    summary = "Cannot select promotion destination; use a valid local output path ending in .zip";
                else if (classification.status() == ExitStatus.OUTPUT)
                    summary = "Cannot prepare or publish promoted Package; inspect the unused destination and local workspace access";
                else if (classification.status() == ExitStatus.INPUT)
                    summary = "Cannot read promotion source; restore the local source archive and read access";
            }
            if (operation.stage() == OperationFailure.Stage.DESCRIPTOR && operation.getCause() instanceof DescriptorProblem descriptor)
                summary = descriptor.advice();
            if (operation.stage() == OperationFailure.Stage.OUTPUT_PROTECTION
                    && operation.getCause() instanceof CheckoutSelection.NeighborPublicationProblem neighbor)
                summary = "Cannot determine protected paths for neighboring target " + identifier(neighbor.source, 320);
            if ((operation.stage() == OperationFailure.Stage.RESOLUTION || operation.stage() == OperationFailure.Stage.LOCK)
                    && operation.getCause() instanceof PackageVerificationException verification
                    && CredentialTechnicalDiagnostic.permitsVerificationAdvice(original, verification))
                summary = verification.getMessage();
            summary += " [" + operation.stage().name() + "]";
        } else if (failure instanceof io.schelm.distribution.PackagedSchemas.SchemaProblem schema) {
            summary = schemaAdvice(schema);
        } else if (failure instanceof ModelRenderFailure model) {
            summary = "Cannot complete " + model.stage().name() + "; check the selected Package and Model source role";
        } else if (release != null && failure instanceof ArtifactChecks.CheckFailure) {
            summary = "Required release output check failed";
        } else if (failure instanceof java.util.concurrent.CancellationException || failure instanceof InterruptedException) {
            summary = "Invocation interrupted; inspect publication state before retrying";
        }
        if (failure instanceof OperationFailure || failure instanceof ModelRenderFailure)
            summary += ". Phase identifies the failing boundary; an implementation defect is also possible";
        err.println("schelm: " + summary);
        if (release != null)
            err.println("schelm: release=" + identifier(release.release) + "; stage=" + identifier(release.stage)
                    + (release.member == null ? "" : "; member=" + identifier(release.member)));
        if (failure instanceof ModelRenderFailure model)
            for (var diagnostic : model.validationDiagnostics())
                err.println("schelm: " + (model.stage() == ModelRenderFailure.Stage.APP_OP_PREPARATION
                        ? identifier(diagnostic.location()) : diagnostic.location()) + ": " + diagnostic.advice());
        // Keep bounded, typed phase facts. Unknown messages/codes are deliberately not projected.
        var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        Throwable current = failure;
        boolean hostConfiguration = false;
        for (int depth = 0; current != null && depth < 12 && visited.add(current); depth++, current = current.getCause()) {
            if (current instanceof DescriptorProblem) hostConfiguration = true;
            if (current != failure && current instanceof io.schelm.distribution.PackagedSchemas.SchemaProblem schema)
                err.println("schelm: " + schemaAdvice(schema));
            if (current instanceof CheckoutProblem problem)
                err.println("schelm: " + identifier(problem.getMessage(), 512));
            if (current instanceof WorkbenchProblem problem)
                err.println("schelm: " + problem.getMessage());
            if (current instanceof io.schelm.api.FactRegistrationFailure fact)
                err.println("schelm: " + (fact.getRepeatedInstance() ? "Repeated Fact instance" : "Duplicate Fact key")
                        + " " + identifier(fact.getKey()) + " at " + identifier(fact.getFirstOrigin(), 1026)
                        + " and " + identifier(fact.getSecondOrigin(), 1026));
            if (current instanceof io.schelm.api.FactPublicationFailure publication)
                err.println("schelm: " + identifier(publication.getProblem(), 512)
                        + "; source=" + identifier(publication.getOrigin(), 1026)
                        + (publication.getConflictingOrigin() == null ? ""
                        : "; other=" + identifier(publication.getConflictingOrigin(), 1026)));
            if (current instanceof io.schelm.api.FactReplacementFailure replacement)
                err.println("schelm: " + identifier(replacement.getMessage(), 512) + "; key=" + identifier(replacement.getKey())
                        + "; stage=" + identifier(replacement.getOrigin(), 1026)
                        + "; other=" + identifier(replacement.getSharedOrigin(), 1026));
            if (current instanceof io.schelm.runtime.OperationsSourceFailure input)
                err.println("schelm: " + identifier(input.getMessage(), 512)
                        + "; source=" + identifier(input.source().getPath())
                        + (input.member() == null ? "" : "; member=" + identifier(input.member()))
                        + (input.relatedSource() == null ? "" : "; other=" + identifier(input.relatedSource().getPath())));
            if (current instanceof io.schelm.runtime.DeclaredInputFailure input) {
                String context = "schelm: declared input=" + identifier(input.name());
                if (input.source() != null) context += "; source=" + identifier(new java.io.File(input.source()).getName())
                        + "; path=" + identifier(input.source());
                else if (input.kind() == io.schelm.runtime.DeclaredInputFailure.Kind.REQUIRED_SELECTION)
                    context += "; source='[not selected]'";
                err.println(context);
                err.println("schelm: " + switch (input.kind()) {
                    case UNKNOWN_SELECTION -> "unknown declaration; allowed declarations="
                            + input.allowed().stream().limit(16).map(FailureDiagnostic::identifier).toList()
                            + (input.allowed().size() > 16 ? "; additional declarations omitted" : "");
                    case REQUIRED_SELECTION -> "source selection is required";
                    case SOURCE_SELECTION -> "select a nonblank local source path relative to the checkout root";
                    case FORMAT -> "unsupported data format; supported extensions: .yaml, .yml, .json";
                    case SOURCE_ACCESS -> "selected source is missing or unreadable";
                    case CONSTRUCTION -> "structured input construction or validation failed";
                });
            }
            if (current instanceof io.schelm.api.FactSelectionFailure selection) {
                err.println("schelm: Fact selection " + selection.getReason() + "; role=" + identifier(selection.getRole())
                        + (selection.getSourceMember() == null ? "; Domain path=" + identifier(selection.getDomainPath())
                            : "; Model member=" + identifier(selection.getSourceMember()))
                        + "; Application=" + identifier(selection.getSource()) + "; Fact=" + identifier(selection.getFactName())
                        + "; Environment=" + identifier(selection.getFactSource())
                        + "; assignment=" + identifier(selection.getAssignmentSource())
                        + "; assignment member=" + identifier(selection.getAssignmentMember())
                        + "; expected type=" + identifier(selection.getExpectedType())
                        + "; actual type=" + identifier(selection.getActualType()) + "; candidates="
                        + selection.getCandidates().stream().limit(16).map(FailureDiagnostic::identifier).toList());
            }
            if (current instanceof PreparationInputFailure input) {
                String site = input.site() == PreparationInputFailure.Site.SOURCE ? "source" : "input";
                err.println("schelm: Preparation " + site + " " + identifier(input.member()) + ": " + identifier(input.advice(), 240));
            }
            if (failure instanceof ModelRenderFailure model && model.stage() == ModelRenderFailure.Stage.APP_OP_PREPARATION
                    && current instanceof PreparedProvisionFailure provision && provision.packageId() != null) {
                err.println("schelm: prepared provision " + provision.reason().name() + ": " + provision.reason().description()
                        + "; Package=" + identifier(provision.packageId()) + "; preparer=" + identifier(provision.preparer()));
                if (provision.declaration() != null) err.println("schelm: provision " + provisionFields(provision.declaration()));
                if (provision.conflicting() != null)
                    err.println("schelm: conflicting provision " + provisionFields(provision.conflicting()));
            }
            if (current instanceof io.schelm.renderexec.SharedValueException shared
                    && shared.producer() instanceof io.schelm.renderexec.RenderExecutionException.PreparationOrigin origin) {
                err.println("schelm: prepared provider for key=" + identifier(shared.keyName())
                        + "; contract=" + identifier(shared.typeName()) + "; operation=" + identifier(shared.operation())
                        + "; Package=" + identifier(origin.packageId()) + "; preparer=" + identifier(origin.preparer())
                        + "; relationship=" + identifier(origin.relationship()));
            }
            // DescriptorDiagnostics has already projected the safe location. Its parser pointer can contain authored keys.
            if (!hostConfiguration && current instanceof io.schelm.api.StructuredInputProblem input)
                err.println("schelm: parser source=" + identifier(input.source(), 1026) + "; pointer=" + identifier(input.pointer())
                        + "; line=" + input.line() + "; column=" + input.column());
            if (current instanceof io.schelm.distribution.CredentialFailure credential)
                err.println("schelm: repository authentication boundary=" + credential.kind().name());
            if (current instanceof io.schelm.distribution.PackageTransferException transfer && transfer.httpStatus() != null)
                err.println("schelm: Package retrieval HTTP status=" + transfer.httpStatus());
            if (current instanceof io.schelm.distribution.PackageTransferException transfer
                    && transfer.kind() == io.schelm.distribution.PackageTransferException.Kind.BODY)
                err.println("schelm: Package retrieval body transport failed before the complete archive arrived");
            if (current instanceof RenderPlanException plan)
                err.println("schelm: renderer phase=" + plan.phase().name() + "; source role=render inputs");
            else if (current instanceof RenderExecutionException execution)
                err.println("schelm: renderer phase=" + execution.phase().name() + "; source role=render inputs; entry="
                        + execution.entryPosition() + (execution.rootPosition() == null ? "" : "; root=" + execution.rootPosition()));
            else if (current instanceof RenderPipeline.ProcessingFailure)
                err.println("schelm: renderer phase=POSTPROCESS; inspect contribution ownership and emitted YAML");
            else if (current instanceof ArtifactChecks.CheckFailure checks) {
                for (var finding : checks.report().findings().stream().limit(8).toList()) {
                    err.println("schelm: output check=" + finding.status().name() + "; code="
                            + (CHECK_CODES.contains(finding.code())
                            || release != null && RELEASE_CHECK_CODES.contains(finding.code()) ? finding.code() : "OTHER"));
                    if (release != null) {
                        var diagnostic = release.targetDiagnostics.get(finding);
                        if (diagnostic instanceof DuplicateIdentity identity) {
                            err.println("schelm: Kubernetes identity group=" + identifier(identity.group(), 254)
                                    + "; kind=" + identifier(identity.kind(), 254)
                                    + "; effective namespace=" + identifier(identity.namespace(), 254)
                                    + "; name=" + identifier(identity.name(), 254));
                        }
                        if ("CONFLICTING_DEFAULT_NAMESPACE".equals(finding.code()))
                            err.println("schelm: Align member namespace defaults or supply explicit namespaces");
                        for (var location : releaseLocations(release, finding.locations())) {
                            String fallback = null;
                            if (diagnostic instanceof FallbackNamespaces namespaces)
                                fallback = location.equals(finding.locations().getFirst()) ? namespaces.first() : namespaces.second();
                            reportReleaseLocation(release, location, fallback, err);
                        }
                    }
                }
                if (release != null) break;
            }

        }
        if (stacktrace) CredentialTechnicalDiagnostic.print(original, err);
        return status;
    }

    private static List<ArtifactChecks.Location> releaseLocations(ReleaseRenderFailure release,
                                                                  List<ArtifactChecks.Location> locations) {
        int limit = 8;
        if (locations.size() <= limit || release.member != null) return locations.stream().limit(limit).toList();
        var prioritized = new ArrayList<ArtifactChecks.Location>();
        var members = new HashSet<String>();
        // Represent both sides of a conflict before showing more documents from any member.
        for (var location : locations) {
            var source = release.sourceAt(location.artifactPosition());
            if (source != null && members.add(source.deploymentKey())) prioritized.add(location);
            if (prioritized.size() == limit) return prioritized;
        }
        for (var location : locations) {
            if (!prioritized.contains(location)) prioritized.add(location);
            if (prioritized.size() == limit) break;
        }
        return prioritized;
    }

    private static void reportReleaseLocation(ReleaseRenderFailure release, ArtifactChecks.Location location,
                                              String fallback, PrintWriter err) {
        var source = release.sourceAt(location.artifactPosition());
        if (source == null && release.member == null) return;
        String member = source == null ? release.member : source.deploymentKey();
        String path = source == null ? location.path() : source.memberPath();
        if (!relativeArtifactPath(path)) return;
        String artifact = source == null ? member + "/" + path : location.path();
        if (!relativeArtifactPath(artifact)) return;
        var line = new StringBuilder("schelm: member=").append(identifier(member))
                .append("; artifact=").append(identifier(artifact, 320))
                .append("; member path=").append(identifier(path, 320));
        if (location.documentPosition() != null && location.documentPosition() >= 0)
            line.append("; document=").append(1L + location.documentPosition());
        if (fallback != null) line.append("; fallback namespace=").append(identifier(fallback, 254));
        var origins = location.origins().stream().filter(origin -> origin.source() != null)
                .map(origin -> origin.source().relativePath()).filter(FailureDiagnostic::relativeArtifactPath)
                .distinct().limit(4).map(pathname -> identifier(pathname, 320)).toList();
        if (!origins.isEmpty()) line.append("; origins=").append(origins);
        err.println(line);
    }

    private static boolean relativeArtifactPath(String path) {
        try {
            return path != null && path.equals(ArtifactPath.normalize(path));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
    private static String schemaAdvice(io.schelm.distribution.PackagedSchemas.SchemaProblem schema) {
        String advice = identifier(schema.problem(), 512) + "; owner=" + identifier(schema.owner(), 320)
                + "; resource=" + identifier(schema.resource());
        if (schema.conflictingOwner() != null) advice += "; conflicting owner=" + identifier(schema.conflictingOwner(), 320);
        return advice;
    }

    private static String provisionFields(PreparedProvisionFailure.Declaration declaration) {
        return "key=" + identifier(declaration.key()) + "; contract=" + identifier(declaration.contract())
                + "; relationship=" + identifier(declaration.relationship());
    }

    // Presentation escaping for deliberately exposed selection identifiers, never general redaction.
    static String identifier(String value) {
        return identifier(value, 120);
    }

    static String identifier(String value, int limit) {
        if (value == null) return "'[unavailable]'";
        var result = new StringBuilder("'");
        value.codePoints().limit(limit).forEach(point -> {
            if (Character.isISOControl(point) || Character.getType(point) == Character.FORMAT
                    || point == 0x2028 || point == 0x2029 || point == '\'' || point == '\\')
                result.append(String.format("\\u%04x", point));
            else result.appendCodePoint(point);
        });
        return result.append("'").toString();
    }

}
