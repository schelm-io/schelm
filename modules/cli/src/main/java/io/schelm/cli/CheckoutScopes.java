// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Explicit catalogue ancestry. Defaults paths are checkout-relative. */
final class CheckoutScopes {
    record Scope(String id, String parent, Path defaults) {
        String defaultsDeclaration() { return member(id, "defaults"); }
    }

    private final Map<String, Scope> scopes;

    private CheckoutScopes(Map<String, Scope> scopes) {
        this.scopes = Collections.unmodifiableMap(scopes);
    }

    static CheckoutScopes read(CheckoutPaths paths, Map<?, ?> input, GitOpsRepository model) throws IOException {
        if (input.containsKey("scopes") && !(input.get("scopes") instanceof Map<?, ?>))
            throw new CheckoutProblem(CheckoutPaths.CONFIG + " / scopes: expected a mapping");
        var scopes = new LinkedHashMap<String, Scope>();
        for (var entry : model.getScopes().values()) {
            var defaults = entry.getDefaults() == null ? null : defaultsPath(paths, entry);
            scopes.put(entry.getName(), new Scope(entry.getName(), entry.getParent(), defaults));
        }
        for (var scope : scopes.values())
            if (scope.parent() != null && !scopes.containsKey(scope.parent()))
                throw new CheckoutProblem(member(scope.id(), "parent") + ": unknown scope " + scope.parent());

        Set<String> checked = new HashSet<>();
        for (String id : scopes.keySet()) {
            Set<String> visiting = new HashSet<>();
            for (String cursor = id; cursor != null && !checked.contains(cursor); cursor = scopes.get(cursor).parent())
                if (!visiting.add(cursor))
                    throw new CheckoutProblem(member(cursor, "parent") + ": cycle in scope parents");
            checked.addAll(visiting);
        }
        return new CheckoutScopes(scopes);
    }

    private static Path defaultsPath(CheckoutPaths paths, RegisteredScope scope) throws IOException {
        Path file;
        try {
            file = paths.local(scope.getDefaults());
            paths.ownPath(file);
            for (String reserved : List.of(".git", ".schelm")) {
                var state = paths.root().resolve(reserved);
                if (RenderOutputPolicy.overlaps(file, state)
                        || RenderOutputPolicy.overlaps(file, RenderOutputPolicy.resolvedPath(state)))
                    throw new CheckoutProblem("Defaults path overlaps managed checkout state: " + scope.getDefaults());
            }
        } catch (IOException | IllegalArgumentException failure) {
            throw new CheckoutProblem(member(scope.getName(), "defaults") + ": invalid source " + scope.getDefaults(), failure);
        }
        return GitOpsRenderer.stage(OperationFailure.Stage.MODEL_SOURCES, () -> {
            try {
                CheckoutPaths.requireInput(file);
                return paths.root().relativize(file);
            } catch (IOException failure) {
                throw new CheckoutProblem(member(scope.getName(), "defaults") + " cannot read " + scope.getDefaults(), failure);
            }
        });
    }

    void requireMembership(String deployment, String scope) {
        if (scope != null && !scopes.containsKey(scope))
            throw new CheckoutProblem(CheckoutPaths.CONFIG + " / deployments." + deployment
                    + ".scope: unknown scope " + scope);
    }

    List<Scope> lineage(String member) {
        var ordered = new ArrayDeque<Scope>();
        for (String id = member; id != null; id = scopes.get(id).parent()) ordered.addFirst(scopes.get(id));
        return List.copyOf(ordered);
    }

    static List<Path> defaults(List<Scope> scopes) {
        return scopes.stream().map(Scope::defaults).filter(Objects::nonNull).toList();
    }

    List<Path> registeredDefaults(Path checkout) {
        return scopes.values().stream().map(Scope::defaults).filter(Objects::nonNull)
                .map(checkout::resolve).distinct().toList();
    }

    String defaultsDeclaration(Path source) {
        return scopes.values().stream().filter(scope -> source.equals(scope.defaults()))
                .findFirst().orElseThrow().defaultsDeclaration();
    }

    private static String member(String id, String field) {
        return CheckoutPaths.CONFIG + " / scopes." + id + "." + field;
    }
}
