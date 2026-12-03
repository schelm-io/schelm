// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.schelm.renderplan.RenderPlanException.Phase.*;

/** Local-file selection and sequential preparation; independent of Schelm Models and output backends. */
public final class RenderPlanner {
    private final RendererCatalog catalog;

    public RenderPlanner(RendererCatalog catalog) {
        this.catalog = java.util.Objects.requireNonNull(catalog, "catalog");
    }

    /** Root order, then String.compareTo on normalized '/'-separated relative paths. No directory symlink traversal. */
    public RenderPlan discover(List<InputRoot> roots) {
        List<SourceSelection> selections = new ArrayList<>();
        Map<String, InputRoot> rootIds = new LinkedHashMap<>();
        for (InputRoot requested : roots) {
            InputRoot root = resolveRoot(requested);
            registerRoot(rootIds, root);
            try (var paths = Files.walk(root.directory())) {
                List<String> names = paths.filter(Files::isRegularFile)
                    .map(path -> relative(root.directory().relativize(path)))
                    .sorted(Comparator.naturalOrder()).toList();
                for (String name : names) {
                    var renderer = catalog.select(Path.of(name).getFileName().toString(), null,
                        origin(root, name), false);
                    if (renderer != null) selections.add(new SourceSelection(root, name, renderer.id()));
                }
            } catch (IOException | java.io.UncheckedIOException failure) {
                throw new RenderPlanException(PLANNING, "Cannot discover " + root, failure);
            }
        }
        return plan(selections);
    }

    /** Exact caller order. Explicit entries obey the same catalog rules and preparation path as discovery. */
    public RenderPlan plan(List<SourceSelection> selections) {
        List<RenderPlan.Entry> entries = new ArrayList<>();
        List<RendererCatalog.Registration> renderers = new ArrayList<>();
        Map<InputRoot, InputRoot> roots = new HashMap<>();
        Map<String, InputRoot> rootIds = new LinkedHashMap<>();
        for (SourceSelection selection : selections) {
            InputRoot root = roots.computeIfAbsent(selection.root(), RenderPlanner::resolveRoot);
            registerRoot(rootIds, root);
            String name;
            try {
                name = normalizedRelative(selection.relativePath());
            } catch (RuntimeException failure) {
                throw new RenderPlanException(PLANNING, "requested renderer '" + selection.rendererId() + "', "
                    + origin(root, selection.relativePath()), failure);
            }
            var renderer = catalog.select(Path.of(name).getFileName().toString(), selection.rendererId(), origin(root, name), true);
            try {
                SourceIdentity source = resolveSource(root, name);
                for (RenderPlan.Entry previous : entries) {
                    if (Files.isSameFile(Path.of(previous.source().uri()), Path.of(source.uri())))
                        throw new RenderPlanException(PLANNING, "Duplicate source selection: renderer '" + previous.rendererId()
                            + "', " + previous.source() + " AND renderer '" + renderer.id() + "', " + source);
                }
                entries.add(new RenderPlan.Entry(source, renderer.id()));
                renderers.add(renderer);
            } catch (IOException failure) {
                throw new RenderPlanException(PLANNING, "renderer '" + renderer.id() + "', " + origin(root, name), failure);
            }
        }
        return new RenderPlan(entries, renderers);
    }

    private static void registerRoot(Map<String, InputRoot> roots, InputRoot root) {
        InputRoot previous = roots.putIfAbsent(root.id(), root);
        if (previous != null && !previous.equals(root))
            throw new RenderPlanException(PLANNING, "Root id '" + root.id() + "' identifies both " + previous + " AND " + root);
    }

    private static InputRoot resolveRoot(InputRoot root) {
        try {
            Path directory = root.directory().toRealPath();
            if (!Files.isDirectory(directory)) throw new IOException("Not a directory");
            return new InputRoot(root.id(), directory);
        } catch (IOException failure) {
            throw new RenderPlanException(PLANNING, "Cannot resolve input root " + root, failure);
        }
    }

    private static String normalizedRelative(String name) {
        Path path = Path.of(name).normalize();
        if (path.isAbsolute() || path.toString().isEmpty() || path.startsWith(".."))
            throw new IllegalArgumentException("Expected a nonempty path within the input root: '" + name + "'");
        return relative(path);
    }

    private static String relative(Path path) {
        return path.toString().replace(path.getFileSystem().getSeparator(), "/");
    }

    private static String origin(InputRoot root, String name) {
        return "root '" + root.id() + "' (" + root.directory().toUri() + ") source '" + name + "'";
    }

    private static SourceIdentity resolveSource(InputRoot root, String name) throws IOException {
        Path path = root.directory().resolve(name).toRealPath();
        if (!path.startsWith(root.directory())) throw new IOException("Source escapes input root: " + path);
        if (!Files.isRegularFile(path)) throw new IOException("Not a regular file: " + path);
        return new SourceIdentity(root, name, path.toUri());
    }

    static PreparedPlan prepare(RenderPlan plan) {
        Snapshots snapshots = new Snapshots();
        List<InputSnapshot> inputs = new ArrayList<>();
        // Capture every selected entry before invoking any renderer, including entries used as dependencies.
        for (RenderPlan.Entry entry : plan.entries()) {
            try {
                InputSnapshot input = snapshots.capture(entry.source().root(), entry.source().relativePath());
                if (!input.source().equals(entry.source())) throw new IOException("Source identity changed since planning");
                inputs.add(input);
            } catch (Exception failure) {
                throw preparationFailure(entry, failure);
            }
        }
        List<PreparedPlan.Entry> prepared = new ArrayList<>();
        for (int i = 0; i < plan.entries().size(); i++) {
            RenderPlan.Entry entry = plan.entries().get(i);
            PreparationContext context = new PreparationContext(entry, snapshots);
            try {
                FileRenderer.PreparedUnit unit = plan.renderers.get(i).renderer().prepare(inputs.get(i), context);
                if (unit == null) throw new IllegalStateException("Renderer returned no prepared unit");
                prepared.add(new PreparedPlan.Entry(entry.rendererId(), inputs.get(i), context.close(), unit));
            } catch (Exception | LinkageError failure) {
                throw preparationFailure(entry, failure);
            } finally {
                context.close();
            }
        }
        return new PreparedPlan(prepared);
    }

    private static RenderPlanException preparationFailure(RenderPlan.Entry entry, Throwable failure) {
        return new RenderPlanException(PREPARATION, "renderer '" + entry.rendererId() + "', " + entry.source(), failure);
    }

    // One invocation, no cache across prepares. Same canonical URI shares bytes, while each alias retains provenance.
    static final class Snapshots {
        private record Location(InputRoot root, String path) {}
        private final Map<Location, InputSnapshot> locations = new HashMap<>();
        private final Map<URI, byte[]> content = new HashMap<>();

        InputSnapshot capture(InputRoot root, String name) throws IOException {
            String normalized = normalizedRelative(name);
            Location location = new Location(root, normalized);
            InputSnapshot previous = locations.get(location);
            if (previous != null) return previous;
            SourceIdentity source = resolveSource(root, normalized);
            byte[] bytes = content.get(source.uri());
            if (bytes == null) {
                bytes = Files.readAllBytes(Path.of(source.uri()));
                content.put(source.uri(), bytes);
            }
            InputSnapshot input = new InputSnapshot(source, bytes);
            locations.put(location, input);
            return input;
        }
    }
}
