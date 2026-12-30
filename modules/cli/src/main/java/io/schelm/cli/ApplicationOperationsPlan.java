// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.api.ModelFileLoader;
import io.schelm.distribution.PreparedProduct;
import io.schelm.runtime.OperationsSourceFailure;
import io.schelm.runtime.OperationsSources;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** Approved application-owned sources in one deployment and stage. */
record ApplicationOperationsPlan(List<OperationsSources.Fragment> fragments, Path assignment) {
    void verifyRoots(Path checkout, PreparedProduct operator) {
        var roots = operator.descriptor().schema().getRoots().getFragments();
        for (var fragment : fragments) {
            var root = roots.get(fragment.alias());
            if (root == null || !root.getRole().equals("fact"))
                throw new OperationsSourceFailure(checkout.relativize(fragment.source().toPath()).toFile(), "path",
                        "Application Operations fragments require a routed single Fact root: " + fragment.alias());
        }
    }

    static ApplicationOperationsPlan select(CheckoutRepository repository, CheckoutRepository.Deployment deployment,
                                            GitOpsDescriptor descriptor, OperationsProject project, String stage)
            throws IOException {
        if (deployment == null) return new ApplicationOperationsPlan(List.of(), null);
        Path descriptorPath = repository.paths.root().relativize(deployment.descriptor());
        int stagePosition = 0;
        for (String name : descriptor.getOperationsChanges().keySet()) {
            stagePosition++;
            if (!repository.policy.getStages().containsKey(name))
                throw new CheckoutProblem(descriptorPath + " /operationsChanges[" + stagePosition
                        + "]: expected a configured repository stage");
        }

        var changes = descriptor.getOperationsChanges().get(stage);
        String repositoryAssignment = deployment.assignments().get(stage);
        Path assignment = repositoryAssignment == null ? null : repository.paths.local(repositoryAssignment);
        if (changes == null || changes.getFragments().isEmpty() && changes.getAssignments() == null)
            return new ApplicationOperationsPlan(List.of(), assignment);

        var scope = new ApplicationOperationsPolicy.Scope(deployment.context(), deployment.id(), stage);
        var grant = repository.grants.get(scope);
        String member = descriptorPath + " /operationsChanges/" + stage;
        var reserved = new HashSet<String>();
        project.getStages().get(stage).getFragments().forEach(fragment -> reserved.addAll(fragment.getReplaces()));
        var handles = new HashSet<String>();
        var fragments = new ArrayList<OperationsSources.Fragment>();
        for (var fragment : changes.getFragments()) {
            int position = fragments.size();
            String location = member + "/fragments/" + position;
            String handle = fragment.getKey();
            var replaced = fragment.getReplaces();
            if (handle == null)
                throw new CheckoutProblem(location + "/key: application Operations fragments require a stable Fact key");
            if (!handles.add(handle))
                throw new CheckoutProblem(location + "/key: repeated application Fact handle " + handle);
            if (!replaced.isEmpty()) {
                if (!replaced.equals(List.of(handle)))
                    throw new CheckoutProblem(location + "/replaces: a single Fact must replace its own handle " + handle);
                if (grant == null || !grant.permitsReplacement(handle))
                    throw denied(location + "/replaces", "replacement of " + handle, scope);
            } else if (grant == null || !grant.additions()) {
                throw denied(location + "/key", "addition of " + handle, scope);
            }
            if (reserved.contains(handle))
                throw new CheckoutProblem(location + ": handle " + handle + " is reserved by an Operations stage replacement");

            Path file = source(repository.paths, grant.root(), fragment.getPath(), location + "/path");
            Path relative = repository.paths.root().relativize(file);
            String alias = OperationsFilePlan.declaredRoute(project, relative);
            var declaration = new OperationsSources.ReplacementSource(deployment.descriptor().toFile(),
                    List.of("operationsChanges", stage, "fragments", Integer.toString(position), "replaces"));
            fragments.add(new OperationsSources.Fragment(file.toFile(), alias, handle, replaced, declaration));
        }
        if (changes.getAssignments() != null) {
            String location = member + "/assignments";
            if (assignment != null)
                throw new CheckoutProblem(location + ": conflicts with " + CheckoutPaths.CONFIG
                        + " /deployments/" + deployment.id() + "/assignments/" + stage);
            if (grant == null || !grant.assignments())
                throw denied(location, "assignment", scope);
            assignment = source(repository.paths, grant.root(), changes.getAssignments(), location);
        }
        return new ApplicationOperationsPlan(List.copyOf(fragments), assignment);
    }

    private static CheckoutProblem denied(String member, String operation, ApplicationOperationsPolicy.Scope scope) {
        return new CheckoutProblem(member + ": " + operation + " denied by " + CheckoutPaths.CONFIG + " / " + scope.member());
    }

    private static Path source(CheckoutPaths paths, Path root, String value, String member) throws IOException {
        Path file;
        try {
            file = paths.local(value);
            paths.ownPath(file);
        } catch (IOException | IllegalArgumentException failure) {
            throw new CheckoutProblem(member + ": expected an unaliased checkout-relative source path", failure);
        }
        if (file.equals(root) || !file.startsWith(root))
            throw new CheckoutProblem(member + ": source must be below granted sourceRoot " + paths.root().relativize(root));
        if (!ModelFileLoader.isYaml(file.toFile()) || Files.exists(file) && !Files.isRegularFile(file))
            throw new CheckoutProblem(member + ": expected a .yaml or .yml file");
        return file;
    }
}
