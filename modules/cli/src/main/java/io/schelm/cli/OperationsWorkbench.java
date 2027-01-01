// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import com.blackbuild.klum.cli.KlumCli;
import io.schelm.cli.CheckoutRepository.Command;
import io.schelm.cli.invocation.OpsAction;
import io.schelm.cli.invocation.OpsFormat;
import io.schelm.cli.invocation.OpsInvocation;
import io.schelm.distribution.PackagedSchemas;
import io.schelm.distribution.PreparedProduct;
import io.schelm.runtime.OperationsInspection;
import io.schelm.runtime.OperationsModels;
import io.schelm.targets.yaml.ManifestYaml;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;

final class OperationsWorkbench {
    ExitStatus execute(OpsInvocation request, PrintWriter out) throws IOException {
        KlumCli.checkCancellation();
        boolean inspect = request.getAction() == OpsAction.INSPECT;
        var target = CheckoutRepository.select(GitOpsTarget.from(request), inspect ? Command.INSPECT : Command.INTRINSIC_OPERATIONS);
        if (inspect) return inspect(target, request.getFormat(), out);
        var deployment = target.selected();
        Path file = request.getFile() == null ? null : GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES,
                () -> deployment.local(request.getFile()));
        var proof = GitOpsRenderer.stage(OperationFailure.Stage.LOCK, deployment::cachedOperator);
        var operator = proof.operations().product();
        var plan = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES,
                () -> new OperationsFilePlan(deployment, operator.descriptor()));
        var schemas = new SchemaExportService();
        switch (request.getAction()) {
            case VALIDATE -> {
                String name = deployment.stageName();
                var stage = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
                    var selected = plan.select(name);
                    selected.requireFiles();
                    return selected;
                });
                var facts = OperationsModels.validate(operator, stage.sources(), deployment.checkout(), name);
                var result = new LinkedHashMap<String, Object>();
                result.put("validated", "operations");
                result.put("stage", name);
                result.put("operationsProfile", deployment.context().profile());
                result.put("factKeys", facts);
                out.print(ManifestYaml.dump(result));
            }
            case TEMPLATE -> template(file, deployment, operator, plan, out);
            case SCHEMAS -> schemas.publishOperations(deployment, schemas.operations(deployment, operator, plan));
            case IDE -> {
                var export = schemas.operations(deployment, operator, plan);
                out.print(GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES,
                        () -> OperationsEditorAssociations.format(deployment, export, request.getEditor())));
            }
            case INSPECT -> throw new IllegalStateException("Inspection requires paired admission");
        }
        return ExitStatus.SUCCESS;
    }

    private static ExitStatus inspect(CheckoutRepository.Target target, OpsFormat format, PrintWriter out) {
        var selection = target.selected();
        var release = target.release();
        // Independent source checks retain their original phase order. Managed inputs follow complete group replay.
        var scoped = release == null ? selection.readScopedApplication() : null;
        var admission = GitOpsRenderer.stage(OperationFailure.Stage.LOCK, target::replayMember);
        if (release != null) scoped = selection.readScopedApplication(release.version());
        var application = admission.application().product();
        var operator = admission.operations().product();
        var files = GitOpsRenderer.modelFiles(selection, operator.descriptor(), scoped);
        var report = OperationsInspection.inspect(application, operator, files.operations(), files.assignments(),
                files.application(), selection.checkout(), selection.deployment().getModels().getInputs(),
                selection.stageName(), scoped);
        var presentation = new OperationsInspectionReport(selection, release, admission, files, report);
        return GitOpsRenderer.stage(OperationFailure.Stage.OUTPUT, () -> {
            String content = format == OpsFormat.JSON ? presentation.json() : presentation.text();
            KlumCli.checkCancellation();
            out.print(content);
            if (out.checkError()) throw new IOException("Cannot write the Operations inspection report");
            return presentation.status();
        });
    }

    private static void template(Path file, CheckoutSelection deployment, PreparedProduct operator,
                                 OperationsFilePlan plan, PrintWriter out) throws IOException {
        var selection = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            var stage = plan.select(deployment.stageName());
            var target = file == null ? stage.sources().environment().toPath() : file;
            var payload = stage.payloads().get(target);
            if (payload == null) throw new WorkbenchProblem("Template path must be a YAML file selected by the stage plan");
            SchemaExportService.requireCompatibleTemplate(plan, target, payload.schema());
            return new Template(target, payload, stage);
        });
        var sources = selection.stage().sources();
        OperationsModels.verifyTemplateRoots(operator, sources);
        var payload = selection.payload();
        String content = PackagedSchemas.operationsSkeleton(operator, payload.declaration(), payload.schema());
        create(deployment, selection.path(), content);
        out.println("Created " + SchemaExportService.relative(deployment, selection.path()));
    }

    private record Template(Path path, OperationsFilePlan.Payload payload, OperationsFilePlan.Stage stage) {}

    private static void create(CheckoutSelection deployment, Path file, String content) {
        GitOpsRenderer.stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            deployment.repository().paths.ownPath(file);
            var protectedPaths = deployment.protectedPaths(file, CheckoutSelection.Publication.TEMPLATE);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS))
                throw new WorkbenchProblem("The Operations file already exists");
            RenderOutputPolicy.protectPath(file, protectedPaths);
            return null;
        });
        GitOpsRenderer.stage(OperationFailure.Stage.OUTPUT, () -> {
            com.blackbuild.klum.cli.KlumCli.checkCancellation();
            Files.createDirectories(file.getParent());
            Path temporary = Files.createTempFile(file.getParent(), ".schelm-ops-", ".tmp");
            try {
                Files.writeString(temporary, content);
                Files.createLink(file, temporary);
            } finally {
                Files.deleteIfExists(temporary);
            }
            return null;
        });
    }
}
