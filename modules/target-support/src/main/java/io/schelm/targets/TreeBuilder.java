// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets;

import groovy.lang.Closure;
import groovy.lang.DelegatesTo;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes a nested, ordered mapping directly; the body states the keys and their nesting in output order. The result is an
 * unmodifiable tree of Maps, Lists and scalars that a serializer can emit, for documents that have no target class.
 *
 * <pre>
 * TreeBuilder.build {
 *     put 'apiVersion', 'external-secrets.io/v1'
 *     nest('metadata') {
 *         put 'name', name
 *         nest('annotations') { put 'argocd.argoproj.io/sync-wave', '-1' }   // one literal key, dots and slash kept
 *     }
 *     putPath 'spec.refreshInterval', '1h'                                  // a dotted path: spec { refreshInterval }
 *     putNull 'spec.target.template'                                          // a deliberate null
 * }
 * </pre>
 *
 * Keys are literal unless the operation says Path. A null value is omitted; only {@code putNull} and {@code putNullPath}
 * write a null. false, zero, empty strings and empty containers are written.
 *
 * <p>Collisions: repeated {@code nest} blocks may add distinct children to the same branch. A Map passed to {@code put} is
 * a complete value, not a branch: later writes below it fail. A second write to one key, or a value that is also a parent,
 * fails when it happens and names the path. Supplied values are validated and copied by {@link TargetValues#freeze(Object)}
 * before anything is created, so a rejected write leaves the tree unchanged and later edits to the inputs do not reach it.
 * GString values become Strings. A {@code nest} body that writes nothing produces no key.
 */
public final class TreeBuilder {
    private final Map<String, Object> root = new LinkedHashMap<>();
    private final List<String> prefix = new ArrayList<>();
    // Branches created by this builder; any other Map in the tree is a supplied complete value.
    private final Set<Map<?, ?>> branches = Collections.newSetFromMap(new IdentityHashMap<>());

    private TreeBuilder() {}

    /**
     * API group and kind of a resource tree.
     *
     * @param group the API group, or the empty string for the core group
     * @param kind the resource kind
     */
    public record ResourceKind(String group, String kind) {
        @Override public String toString() { return (group.isEmpty() ? "" : group + "/") + kind; }
    }

    /**
     * Reads the resource identity from its {@code apiVersion} and {@code kind} fields.
     *
     * @param tree the resource tree with a supported version string and a nonblank String kind
     * @return the API group and resource kind; a core version such as v1 has an empty group
     * @throws IllegalArgumentException if either identity field is missing or malformed
     */
    public static ResourceKind kindOf(Map<String, Object> tree) {
        if (!(tree.get("apiVersion") instanceof String version) || !version.matches("(?:[a-z0-9.-]+/)?[A-Za-z0-9]+")
                || !(tree.get("kind") instanceof String kind) || kind.isBlank())
            throw new IllegalArgumentException("A tree resource needs string apiVersion and kind");
        return new ResourceKind(version.contains("/") ? version.split("/", 2)[0] : "", kind);
    }

    /**
     * Executes a configuration closure and freezes its ordered result.
     * The body uses a fresh TreeBuilder as delegate with DELEGATE_FIRST resolution; its return value is ignored.
     *
     * @param body the configuration closure that writes the tree's keys and nested values
     * @return a deeply unmodifiable copy of the completed tree, preserving insertion order
     * @throws IllegalArgumentException if a written key, path or value is unsupported
     * @throws IllegalStateException if a write collides with an earlier value or branch
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> build(
            @DelegatesTo(value = TreeBuilder.class, strategy = Closure.DELEGATE_FIRST) Closure<?> body) {
        var tree = new TreeBuilder();
        tree.block(body);
        return (Map<String, Object>) TargetValues.freeze(tree.root);
    }

    /**
     * Writes one literal key. A null value skips the write; false, zero and empty values are retained.
     *
     * @param key the nonblank literal key; dots and slashes do not create nested paths
     * @param value a supported scalar, List or String-keyed Map to copy, or null to omit this write
     * @throws IllegalArgumentException if a non-skipped write has an invalid key or unsupported value
     * @throws IllegalStateException if the key already has a value or is an existing branch
     * @see #putNull(String)
     */
    public void put(String key, Object value) { if (value != null) store(List.of(literalKey(key)), value); }

    /**
     * Executes a nested block under a literal key. Repeated blocks can add distinct children to the same branch;
     * a body that writes nothing creates no key.
     *
     * @param key the nonblank literal key; dots and slashes remain part of that key
     * @param body the nested configuration closure, using the same builder at the new path prefix
     * @throws IllegalArgumentException if the key or a nested write is invalid
     * @throws IllegalStateException if a nested write collides with an earlier value or branch
     */
    public void nest(String key,
            @DelegatesTo(value = TreeBuilder.class, strategy = Closure.DELEGATE_FIRST) Closure<?> body) {
        enter(List.of(literalKey(key)), body);
    }

    /**
     * Writes an explicit null under a literal key.
     *
     * @param key the nonblank literal key; dots and slashes remain part of that key
     * @throws IllegalArgumentException if the key is null or blank
     * @throws IllegalStateException if the key already has a value or is an existing branch
     */
    public void putNull(String key) { store(List.of(literalKey(key)), null); }

    /**
     * Writes a value at a dotted path, creating nested mappings. A null value skips the write.
     *
     * @param dottedPath the path relative to the current block, with nonblank segments separated by dots
     * @param value a supported scalar, List or String-keyed Map to copy, or null to omit this write
     * @throws IllegalArgumentException if a non-skipped write has an invalid path or unsupported value
     * @throws IllegalStateException if the path collides with an earlier value or branch
     * @see #putNullPath(String)
     */
    public void putPath(String dottedPath, Object value) { if (value != null) store(segments(dottedPath), value); }

    /**
     * Executes a nested block at a dotted path. Repeated blocks can add distinct children to the same branch;
     * a body that writes nothing creates no key.
     *
     * @param dottedPath the path relative to the current block, with nonblank segments separated by dots
     * @param body the nested configuration closure, using the same builder at the new path prefix
     * @throws IllegalArgumentException if the path or a nested write is invalid
     * @throws IllegalStateException if a nested write collides with an earlier value or branch
     */
    public void nestPath(String dottedPath,
            @DelegatesTo(value = TreeBuilder.class, strategy = Closure.DELEGATE_FIRST) Closure<?> body) {
        enter(segments(dottedPath), body);
    }

    /**
     * Writes an explicit null at a dotted path, creating nested mappings.
     *
     * @param dottedPath the path relative to the current block, with nonblank segments separated by dots
     * @throws IllegalArgumentException if the path is null or contains a blank segment
     * @throws IllegalStateException if the path collides with an earlier value or branch
     */
    public void putNullPath(String dottedPath) { store(segments(dottedPath), null); }

    private void enter(List<String> relative, Closure<?> body) {
        prefix.addAll(relative);
        try { block(body); }
        finally { for (int i = 0; i < relative.size(); i++) prefix.remove(prefix.size() - 1); }
    }

    private void block(Closure<?> body) {
        Closure<?> bound = body.rehydrate(this, body.getOwner(), body.getThisObject());
        bound.setResolveStrategy(Closure.DELEGATE_FIRST);
        bound.call();
    }

    @SuppressWarnings("unchecked")
    private void store(List<String> relative, Object value) {
        List<String> full = new ArrayList<>(prefix);
        full.addAll(relative);
        Object snapshot = TargetValues.freeze(value, display(full));
        // Check the whole path first so a rejected write creates no parent branches.
        Map<String, Object> node = root;
        int existingDepth = 0;
        for (; existingDepth < full.size() - 1 && node != null; existingDepth++) {
            Object next = node.get(full.get(existingDepth));
            if (next == null && !node.containsKey(full.get(existingDepth))) { node = null; break; }
            if (!(next instanceof Map<?, ?> map) || !branches.contains(map))
                throw new IllegalStateException("Key '" + display(full.subList(0, existingDepth + 1))
                        + "' holds a value and is also a parent of '" + display(full) + "'");
            node = (Map<String, Object>) map;
        }
        if (node != null && node.containsKey(full.get(full.size() - 1)))
            throw new IllegalStateException("Key '" + display(full) + "' is written twice");
        node = root;
        for (int i = 0; i < full.size() - 1; i++) {
            node = (Map<String, Object>) node.computeIfAbsent(full.get(i), key -> {
                var branch = new LinkedHashMap<String, Object>();
                branches.add(branch);
                return branch;
            });
        }
        node.put(full.get(full.size() - 1), snapshot);
    }

    private static String literalKey(String key) {
        if (key == null || key.isBlank()) throw new IllegalArgumentException("A key must not be blank");
        return key;
    }

    private static List<String> segments(String dotted) {
        if (dotted == null) throw new IllegalArgumentException("A path must not be null");
        List<String> parts = Arrays.asList(dotted.split("\\.", -1));
        if (parts.stream().anyMatch(String::isBlank))
            throw new IllegalArgumentException("Path '" + dotted + "' has a blank segment");
        return parts;
    }

    // Literal keys may contain dots or slashes, so quote those segments to keep the path unambiguous.
    private static String display(List<String> path) {
        var shown = new ArrayList<String>();
        for (String s : path) shown.add(s.contains(".") || s.contains("/") || s.contains(" ") ? '"' + s + '"' : s);
        return String.join(".", shown);
    }
}
