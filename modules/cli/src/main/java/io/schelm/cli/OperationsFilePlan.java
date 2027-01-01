// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.api.ModelFileLoader;
import io.schelm.distribution.PackagedSchemas;
import io.schelm.distribution.ProductDescriptor;
import io.schelm.distribution.schema.EnvironmentDeclaration;
import io.schelm.distribution.schema.FragmentDeclaration;
import io.schelm.distribution.schema.TypeDeclaration;
import io.schelm.runtime.OperationsSources;
import io.schelm.runtime.OperationsSourceFailure;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Selects and routes the explicitly authored Operations files for both rendering and schema export. */
final class OperationsFilePlan {
    private final CheckoutSelection deployment;
    private final EnvironmentDeclaration environment;
    private final Map<String, FragmentDeclaration> fragments;
    private final List<Route> routes;

    OperationsFilePlan(CheckoutSelection deployment, ProductDescriptor operator) {
        this.deployment = deployment;
        var roots = operator.schema().getRoots();
        environment = roots.getEnvironment();
        fragments = roots.getFragments();
        if (deployment.explicitRoutes()) {
            routes = declaredRoutes(deployment.project());
        } else {
            routes = List.of(new Route("databases.yaml", null, "databaseGroup"),
                            new Route(null, ".database.yaml", "postgres")).stream()
                    .filter(route -> fragments.containsKey(route.alias())).toList();
        }
        for (var route : routes)
            if (!fragments.containsKey(route.alias()))
                throw new OperationsSourceFailure(deployment.projectFile().toFile(), "routes", "Unknown Operations fragment root in route " + route);
    }

    record Payload(TypeDeclaration declaration, String schema) {}

    record Stage(OperationsSources sources, Map<Path, Payload> payloads) {
        List<Path> paths() {
            var paths = new ArrayList<Path>();
            paths.add(sources.environment().toPath());
            if (sources.overlay() != null) paths.add(sources.overlay().toPath());
            sources.shared().forEach(fragment -> paths.add(fragment.source().toPath()));
            sources.stage().forEach(fragment -> paths.add(fragment.source().toPath()));
            return paths;
        }

        List<Path> requireFiles() throws IOException {
            var paths = paths();
            for (var path : paths) CheckoutPaths.requireInput(path);
            return paths;
        }
    }

    Stage select(String name) throws IOException {
        var config = deployment.project().getStages().get(name);
        Path base = deployment.operationsSource(config.getEnvironment());
        Path overlay = config.getOverlay() == null ? null : deployment.operationsSource(config.getOverlay());
        var selected = new ArrayList<Path>();
        selected.add(base);
        var schemas = new LinkedHashMap<Path, Payload>();
        if (ModelFileLoader.isYaml(base.toFile())) schemas.put(base, new Payload(environment, environmentBody()));
        if (overlay != null) {
            requireYaml(base);
            requireYaml(overlay);
            if (environment.getStageOverrideMembers().isEmpty())
                throw new IllegalArgumentException("Operations Environment does not declare stageOverrideMembers: " + overlay);
            selected.add(overlay);
            schemas.put(overlay, new Payload(environment, PackagedSchemas.overlayName(environment)));
        }
        var shared = shared(selected, schemas);
        var stage = new ArrayList<OperationsSources.Fragment>();
        int position = 0;
        for (var source : config.getFragments()) {
            var fragment = fragment(source, source.getReplaces(), selected, schemas);
            var replacement = replacementSource(name, position++);
            stage.add(new OperationsSources.Fragment(fragment.source(), fragment.alias(), fragment.key(), fragment.replaces(), replacement));
        }
        if (name.equals(deployment.stageName())) {
            for (var fragment : deployment.applicationOperations().fragments()) {
                var declaration = fragments.get(fragment.alias());
                Path path = fragment.source().toPath();
                selected.add(path);
                schemas.put(path, new Payload(declaration, declaration.authoringSchema()));
                stage.add(fragment);
            }
        }
        requireDistinct(selected);
        return new Stage(new OperationsSources(base.toFile(), overlay == null ? null : overlay.toFile(), shared, stage), Map.copyOf(schemas));
    }

    List<Stage> configuredStages() throws IOException {
        var stages = new ArrayList<Stage>();
        for (String name : deployment.project().getStages().keySet()) stages.add(select(name));
        return stages;
    }

    private List<OperationsSources.Fragment> shared(List<Path> selected, Map<Path, Payload> schemas) throws IOException {
        var shared = new ArrayList<OperationsSources.Fragment>();
        for (var source : deployment.project().getShared())
            shared.add(fragment(source, List.of(), selected, schemas));
        return shared;
    }

    String environmentBody() { return PackagedSchemas.environmentBody(environment); }

    private OperationsSources.ReplacementSource replacementSource(String stage, int position) {
        return new OperationsSources.ReplacementSource(deployment.projectFile().toFile(),
                List.of("stages", stage, "fragments", Integer.toString(position), "replaces"));
    }

    private OperationsSources.Fragment fragment(SharedOperationsFragment source, List<String> replaces,
                                               List<Path> selected, Map<Path, Payload> schemas) throws IOException {
        Path path = deployment.operationsSource(source.getPath());
        requireYaml(path);
        var declaration = fragments.get(route(routes, path).alias());
        boolean needsKey = declaration.getRole().equals("fact") || declaration.keyedBody();
        if (needsKey != (source.getKey() != null))
            throw new OperationsSourceFailure(path.toFile(), "key",
                    needsKey ? "Explicit fragment key required" : "Unkeyed group cannot select a root key");
        selected.add(path);
        schemas.put(path, new Payload(declaration, declaration.authoringSchema()));
        return new OperationsSources.Fragment(path.toFile(), declaration.getAlias(), source.getKey(), replaces);
    }

    static String declaredRoute(OperationsProject project, Path path) {
        return route(declaredRoutes(project), path).alias();
    }

    private static List<Route> declaredRoutes(OperationsProject project) {
        return project.getRoutes().stream()
                .map(route -> new Route(route.getFileName(), route.getSuffix(), route.getRoot())).toList();
    }

    private static Route route(List<Route> routes, Path path) {
        String basename = path.getFileName().toString();
        var matches = routes.stream().filter(route -> route.matches(basename)).toList();
        if (matches.size() != 1)
            throw new OperationsSourceFailure(path.toFile(), null,
                    matches.isEmpty() ? "No fragment route" : "Ambiguous fragment routes " + matches);
        return matches.getFirst();
    }

    private static void requireYaml(Path path) {
        if (!ModelFileLoader.isYaml(path.toFile()))
            throw new IllegalArgumentException("Operations fragment and overlay documents require .yaml or .yml: " + path);
    }

    static void requireDistinct(List<Path> selected) throws IOException {
        var canonical = new LinkedHashMap<Path, Path>();
        for (Path path : selected) {
            Path resolved = RenderOutputPolicy.resolvedPath(path);
            Path previous = canonical.putIfAbsent(resolved, path);
            if (previous != null) throw aliases(previous, path);
            if (!Files.exists(path)) continue;
            for (Path other : canonical.values()) {
                if (!other.equals(path) && aliasesExistingInput(path, other))
                    throw aliases(other, path);
            }
        }
    }

    static void requireSeparateInputs(Path checkout, List<Path> granted, Iterable<Path> registered) throws IOException {
        for (Path source : granted) {
            if (!Files.exists(source)) continue;
            for (Path input : registered)
                if (aliasesExistingInput(source, input))
                    throw aliases(checkout.relativize(input), checkout.relativize(source));
        }
    }

    private static boolean aliasesExistingInput(Path source, Path input) throws IOException {
        return Files.exists(input) && Files.isSameFile(source, input);
    }

    private static IllegalArgumentException aliases(Path first, Path second) {
        return new OperationsSourceFailure(second.toFile(), null, "Model input names select the same file", first.toFile());
    }

    private record Route(String basename, String suffix, String alias) {
        boolean matches(String name) {
            return basename == null ? name.length() > suffix.length() && name.endsWith(suffix) : basename.equals(name);
        }
        @Override public String toString() {
            return (basename == null ? "suffix=" + suffix : "fileName=" + basename) + " -> " + alias;
        }
    }
}
