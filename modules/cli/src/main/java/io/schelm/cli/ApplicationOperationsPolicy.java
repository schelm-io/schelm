// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Admits repository-owned grants independently of the deployment's requests. */
final class ApplicationOperationsPolicy {
    private ApplicationOperationsPolicy() {}

    record Scope(String context, String deployment, String stage) {
        String member() {
            return "applicationOperations." + context + "." + deployment + "." + stage;
        }
    }

    record Grant(Path root, boolean additions, boolean replacements, boolean assignments, Set<String> replaceHandles) {
        boolean permitsReplacement(String handle) {
            return replacements && (replaceHandles == null || replaceHandles.contains(handle));
        }
    }

    static Map<Scope, Grant> read(CheckoutRepository repository) throws IOException {
        var grants = new LinkedHashMap<Scope, Grant>();
        var reserved = new ArrayList<>(List.of(repository.source, repository.lockDirectory));
        for (String directory : List.of(".git", ".schelm", "schemas", "ops-schemas", ".idea", ".vscode"))
            reserved.add(repository.paths.root().resolve(directory));
        repository.operations.values().forEach(context -> {
            reserved.add(context.sourceRoot());
            reserved.add(context.project());
        });
        repository.deployments.values().forEach(deployment -> reserved.add(deployment.descriptor()));

        for (var context : repository.policy.getApplicationOperations().entrySet()) {
            String contextMember = "applicationOperations." + context.getKey();
            if (!repository.operations.containsKey(context.getKey()))
                throw invalid(contextMember, "use a registered Operations context");
            for (var deployment : mapping(context.getValue(), contextMember).entrySet()) {
                String deploymentMember = contextMember + "." + deployment.getKey();
                if (!repository.deployments.containsKey(deployment.getKey()))
                    throw invalid(deploymentMember, "use a registered deployment");
                for (var stage : mapping(deployment.getValue(), deploymentMember).entrySet()) {
                    var scope = new Scope(context.getKey(), (String) deployment.getKey(), (String) stage.getKey());
                    if (!repository.policy.getStages().containsKey(scope.stage()))
                        throw invalid(scope.member(), "use a configured repository stage");
                    var grant = grant(repository, scope, mapping(stage.getValue(), scope.member()));
                    for (Path protectedPath : reserved)
                        if (RenderOutputPolicy.overlaps(grant.root(), protectedPath)
                                || RenderOutputPolicy.overlaps(grant.root(), RenderOutputPolicy.resolvedPath(protectedPath)))
                            throw invalid(scope.member() + ".sourceRoot", "overlaps protected checkout path "
                                    + repository.paths.root().relativize(protectedPath));
                    for (var existing : grants.entrySet())
                        if (!existing.getKey().deployment().equals(scope.deployment())
                                && RenderOutputPolicy.overlaps(grant.root(), existing.getValue().root()))
                            throw invalid(scope.member() + ".sourceRoot", "overlaps " + existing.getKey().member() + ".sourceRoot");
                    grants.put(scope, grant);
                }
            }
        }
        return Map.copyOf(grants);
    }

    private static Grant grant(CheckoutRepository repository, Scope scope, Map<?, ?> values) throws IOException {
        String member = scope.member();
        ApplicationOperationsGrant model;
        try {
            model = ApplicationOperationsGrant.Create.FromStruct(values, CheckoutPaths.CONFIG + " / " + member);
        } catch (Exception | LinkageError | AssertionError failure) {
            throw DescriptorDiagnostics.describe(ApplicationOperationsGrant.class, repository.source.toFile(),
                    CheckoutPaths.CONFIG + " / " + member, values, failure);
        }
        boolean replacements = Boolean.TRUE.equals(model.getReplacements());
        Set<String> allowlist = null;
        if (values.containsKey("replaceHandles")) {
            if (!replacements) throw invalid(member + ".replaceHandles", "requires replacements: true");
            var handles = model.getReplaceHandles();
            allowlist = Set.copyOf(handles);
            if (allowlist.size() != handles.size() || handles.stream().anyMatch(String::isBlank))
                throw invalid(member + ".replaceHandles", "use distinct, nonblank Fact handles");
        }
        Path root;
        try {
            root = repository.paths.local(model.getSourceRoot());
            repository.paths.ownPath(root);
            if (Files.exists(root) && !Files.isDirectory(root))
                throw new CheckoutProblem("use a directory below the checkout");
        } catch (IOException | IllegalArgumentException failure) {
            throw new CheckoutProblem(CheckoutPaths.CONFIG + " / " + member + ".sourceRoot: invalid checkout directory", failure);
        }
        return new Grant(root, Boolean.TRUE.equals(model.getAdditions()), replacements,
                Boolean.TRUE.equals(model.getAssignments()), allowlist);
    }

    private static Map<?, ?> mapping(Object value, String member) {
        if (value instanceof Map<?, ?> map) return map;
        throw invalid(member, "expected a mapping");
    }

    private static CheckoutProblem invalid(String member, String reason) {
        return new CheckoutProblem(CheckoutPaths.CONFIG + " / " + member + ": " + reason);
    }
}
