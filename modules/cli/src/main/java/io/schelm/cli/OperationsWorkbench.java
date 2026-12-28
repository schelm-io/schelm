// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.cli.invocation.OpsInvocation;
import io.schelm.distribution.PackagedSchemas;
import io.schelm.distribution.PreparedProduct;
import io.schelm.runtime.OperationsModels;
import io.schelm.targets.yaml.ManifestYaml;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;

final class OperationsWorkbench {
    void execute(OpsInvocation request, PrintWriter out) throws IOException {
        var deployment = CheckoutDeployment.read(new File(request.getCheckout()), request.getDeployment());
        var operator = GitOpsRenderer.stage(OperationFailure.Stage.LOCK, deployment::cachedOperator);
        var plan = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES,
                () -> new OperationsFilePlan(deployment, operator.descriptor()));
        var schemas = new SchemaExportService();
        switch (request.getAction()) {
            case VALIDATE -> {
                String name = request.getEnvironment();
                var stage = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
                    var selected = plan.select(name);
                    var paths = new ArrayList<>(selected.requireFiles());
                    paths.add(deployment.descriptor());
                    paths.add(deployment.lock());
                    if (deployment.projectFile() != null) paths.add(deployment.projectFile());
                    OperationsFilePlan.requireDistinct(paths);
                    return selected;
                });
                var facts = OperationsModels.validate(operator, stage.sources(), deployment.checkout(), name);
                var result = new LinkedHashMap<String, Object>();
                result.put("validated", "operations");
                result.put("stage", name);
                result.put("operatorProfile", deployment.deployment().getOperatorProfile());
                result.put("factKeys", facts);
                out.print(ManifestYaml.dump(result));
            }
            case INIT -> {
                schemas.operations(deployment, operator, plan);
                Path file = deployment.projectFile();
                if (file == null) {
                    file = deployment.checkout().resolve("ops.schelm.yaml");
                    create(deployment, file, null, ManifestYaml.dump(deployment.projectInput()));
                    out.println("Created " + SchemaExportService.relative(deployment, file));
                } else {
                    out.println("Selected Operations project " + SchemaExportService.relative(deployment, file));
                }
            }
            case TEMPLATE -> template(request, deployment, operator, plan, out);
            case SCHEMAS -> schemas.publishOperations(deployment, schemas.operations(deployment, operator, plan));
            case IDE -> {
                var export = schemas.operations(deployment, operator, plan);
                out.print(GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES,
                        () -> OperationsEditorAssociations.format(deployment, export, request.getEditor())));
            }
        }
    }

    private static void template(OpsInvocation request, CheckoutDeployment deployment, PreparedProduct operator,
                                 OperationsFilePlan plan, PrintWriter out) throws IOException {
        var selection = GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            var stage = plan.select(request.getEnvironment());
            var target = request.getFile() == null ? stage.sources().environment().toPath() : deployment.local(request.getFile());
            var payload = stage.payloads().get(target);
            if (payload == null) throw new WorkbenchProblem("Template path must be a YAML file selected by the stage plan");
            return new Template(target, payload, stage);
        });
        var sources = selection.stage().sources();
        OperationsModels.verifyTemplateRoots(operator, sources);
        var payload = selection.payload();
        String content = PackagedSchemas.operationsSkeleton(operator, payload.declaration(), payload.schema());
        create(deployment, selection.path(), selection.path(), content);
        out.println("Created " + SchemaExportService.relative(deployment, selection.path()));
    }

    private record Template(Path path, OperationsFilePlan.Payload payload, OperationsFilePlan.Stage stage) {}

    private static void create(CheckoutDeployment deployment, Path file, Path template, String content) {
        GitOpsRenderer.stage(OperationFailure.Stage.OUTPUT_PROTECTION, () -> {
            var checkout = deployment.checkout();
            var protectedPaths = deployment.protectedInputs(template);
            protectedPaths.addAll(deployment.neighbors(template));
            protectedPaths.add(deployment.schemaDirectory());
            protectedPaths.add(deployment.operationsSchemaDirectory());
            for (String reserved : new String[]{".git", ".schelm", ".idea", ".vscode"})
                protectedPaths.add(checkout.resolve(reserved));
            var render = deployment.deployment().getRender();
            if (render != null && render.getOutput() != null) protectedPaths.add(deployment.local(render.getOutput()));
            if (!file.startsWith(checkout) || file.equals(checkout)
                    || !RenderOutputPolicy.resolvedPath(file).equals(checkout.toRealPath().resolve(checkout.relativize(file))))
                throw new WorkbenchProblem("Operations files must use their own checkout paths");
            for (Path dir = file.getParent(); !dir.equals(checkout); dir = dir.getParent())
                if (Files.isSymbolicLink(dir)) throw new WorkbenchProblem("Operations files cannot use symlinked directories");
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
