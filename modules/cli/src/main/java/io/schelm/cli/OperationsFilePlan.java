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
    private final CheckoutDeployment deployment;
    private final EnvironmentDeclaration environment;
    private final Map<String, FragmentDeclaration> fragments;
    private final List<Route> routes;

    OperationsFilePlan(CheckoutDeployment deployment, ProductDescriptor operator) {
        this.deployment = deployment;
        var roots = operator.schema().getRoots();
        environment = roots.getEnvironment();
        fragments = roots.getFragments();
        if (deployment.explicitRoutes()) {
            routes = deployment.project().getRoutes().stream()
                    .map(route -> new Route(route.getFileName(), route.getSuffix(), route.getRoot())).toList();
        } else {
            routes = List.of(new Route("databases.yaml", null, "databaseGroup"),
                            new Route(null, ".database.yaml", "postgres")).stream()
                    .filter(route -> fragments.containsKey(route.alias())).toList();
        }
        for (var route : routes)
            if (!fragments.containsKey(route.alias()))
                throw new OperationsSourceFailure(deployment.projectFile() == null ? deployment.descriptor().toFile()
                        : deployment.projectFile().toFile(), "routes", "Unknown Operator fragment root in route " + route);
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
            for (var path : paths) CheckoutDeployment.requireInput(path);
            return paths;
        }
    }

    Stage select(String name) throws IOException {
        var config = deployment.project().getStages().get(name);
        Path base = deployment.environment(name);
        Path overlay = config == null || config.getOverlay() == null ? null : deployment.local(config.getOverlay());
        var selected = new ArrayList<Path>();
        selected.add(base);
        var schemas = new LinkedHashMap<Path, Payload>();
        if (ModelFileLoader.isYaml(base.toFile())) schemas.put(base, new Payload(environment, environmentBody()));
        if (overlay != null) {
            requireYaml(base);
            requireYaml(overlay);
            if (environment.getStageOverrideMembers().isEmpty())
                throw new IllegalArgumentException("Operator Environment does not declare stageOverrideMembers: " + overlay);
            selected.add(overlay);
            schemas.put(overlay, new Payload(environment, PackagedSchemas.overlayName(environment)));
        }
        var shared = shared(selected, schemas);
        var stage = new ArrayList<OperationsSources.Fragment>();
        if (config != null) {
            int position = 0;
            for (var source : config.getFragments()) {
                var fragment = fragment(source, source.getReplaces(), selected, schemas);
                var replacement = replacementSource(name, position++);
                stage.add(new OperationsSources.Fragment(fragment.source(), fragment.alias(), fragment.key(), fragment.replaces(), replacement));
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

    Map<Path, Payload> defaultFragmentSchemas() throws IOException {
        var selected = new ArrayList<Path>();
        var schemas = new LinkedHashMap<Path, Payload>();
        shared(selected, schemas);
        requireDistinct(selected);
        return schemas;
    }

    private List<OperationsSources.Fragment> shared(List<Path> selected, Map<Path, Payload> schemas) throws IOException {
        var shared = new ArrayList<OperationsSources.Fragment>();
        for (var source : deployment.project().getShared())
            shared.add(fragment(source, List.of(), selected, schemas));
        return shared;
    }

    String environmentBody() { return PackagedSchemas.environmentBody(environment); }

    private OperationsSources.ReplacementSource replacementSource(String stage, int position) {
        var path = deployment.projectFile();
        var members = new ArrayList<String>();
        if (path == null) {
            path = deployment.descriptor();
            members.add("operations");
        }
        members.addAll(List.of("stages", stage, "fragments", Integer.toString(position), "replaces"));
        return new OperationsSources.ReplacementSource(path.toFile(), members);
    }

    private OperationsSources.Fragment fragment(SharedOperationsFragment source, List<String> replaces,
                                               List<Path> selected, Map<Path, Payload> schemas) throws IOException {
        Path path = deployment.local(source.getPath());
        requireYaml(path);
        String basename = path.getFileName().toString();
        var matches = routes.stream().filter(route -> route.matches(basename)).toList();
        if (matches.size() != 1)
            throw new OperationsSourceFailure(path.toFile(), null,
                    matches.isEmpty() ? "No fragment route" : "Ambiguous fragment routes " + matches);
        var declaration = fragments.get(matches.getFirst().alias());
        boolean needsKey = declaration.getRole().equals("fact") || declaration.keyedBody();
        if (needsKey != (source.getKey() != null))
            throw new OperationsSourceFailure(path.toFile(), "key",
                    needsKey ? "Explicit fragment key required" : "Unkeyed group cannot select a root key");
        selected.add(path);
        schemas.put(path, new Payload(declaration, declaration.authoringSchema()));
        return new OperationsSources.Fragment(path.toFile(), declaration.getAlias(), source.getKey(), replaces);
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
                if (!other.equals(path) && Files.exists(other) && Files.isSameFile(other, path))
                    throw aliases(other, path);
            }
        }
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
