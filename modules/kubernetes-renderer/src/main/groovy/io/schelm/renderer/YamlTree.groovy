// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer


/**
 * Writes a nested mapping directly; the body states the keys and their nesting in output order. The result is an ordinary
 * ordered Map that the YAML emitter can serialize, for resources that have no target class.
 *
 * <pre>
 * YamlTree.build {
 *     put 'apiVersion', 'external-secrets.io/v1'
 *     nest('metadata') {
 *         put 'name', name
 *         nest('annotations') { put 'argocd.argoproj.io/sync-wave', '-1' }   // one literal key, dots and slash kept
 *     }
 *     putPath 'spec.refreshInterval', '1h'                                  // a dotted path: spec { refreshInterval }
 *     putNull 'spec.target.template'                                          // a deliberate YAML null
 * }
 * </pre>
 *
 * Keys are literal unless the operation says Path. A null value is omitted; only {@code putNull} and {@code putNullPath}
 * write a null. false, zero, empty strings and empty containers are written. A second write to the same key, or a value
 * that is also a parent, fails when it happens and names the path. Supplied Maps and Lists are copied, so changing them
 * after the call does not change the tree. A {@code nest} body that writes nothing produces no key.
 * The body is a closure whose delegate is the tree: unqualified calls resolve against the tree first.
 */
final class YamlTree {
    private final Map<String, Object> root = new LinkedHashMap<>()
    private final List<String> prefix = []
    private final Set<Map<String, Object>> branches = Collections.newSetFromMap(new IdentityHashMap<Map<String, Object>, Boolean>())

    private YamlTree() {}

    static Map<String, Object> build(@DelegatesTo(value = YamlTree, strategy = Closure.DELEGATE_FIRST) Closure<?> body) {
        YamlTree tree = new YamlTree()
        tree.block(body)
        tree.root
    }

    /** One key, taken literally, with a value; a null value writes nothing. */
    void put(String key, Object value) { if (value != null) store([literalKey(key)], value) }

    /** A nested block under one literal key. */
    void nest(String key, @DelegatesTo(value = YamlTree, strategy = Closure.DELEGATE_FIRST) Closure<?> body) { enter([literalKey(key)], body) }

    /** One explicit null under a literal key. */
    void putNull(String key) { store([literalKey(key)], null) }

    /** A dotted path, expanded into nested mappings, with a value; a null value writes nothing. */
    void putPath(String dottedPath, Object value) { if (value != null) store(segments(dottedPath), value) }

    /** A nested block under a dotted path, expanded into nested mappings. */
    void nestPath(String dottedPath, @DelegatesTo(value = YamlTree, strategy = Closure.DELEGATE_FIRST) Closure<?> body) { enter(segments(dottedPath), body) }

    /** One explicit null at a dotted path. */
    void putNullPath(String dottedPath) { store(segments(dottedPath), null) }

    private void enter(List<String> relative, Closure<?> body) {
        prefix.addAll(relative)
        try { block(body) } finally { for (int i = 0; i < relative.size(); i++) prefix.remove(prefix.size() - 1) }
    }

    private void block(Closure<?> body) {
        Closure<?> bound = body.rehydrate(this, body.owner, body.thisObject)
        bound.resolveStrategy = Closure.DELEGATE_FIRST
        bound.call()
    }

    private void store(List<String> relative, Object value) {
        List<String> full = new ArrayList<>(prefix)
        full.addAll(relative)
        Map<String, Object> node = root
        for (int i = 0; i < full.size() - 1; i++) {
            String key = full[i]
            if (!node.containsKey(key)) {
                Map<String, Object> branch = new LinkedHashMap<>()
                branches.add(branch)
                node[key] = branch
            }
            Object existing = node[key]
            if (!(existing instanceof Map) || !branches.contains((Map<String, Object>) existing))
                throw new IllegalStateException("Key '${display(full.take(i + 1))}' holds a value and is also a parent of '${display(full)}'")
            node = (Map<String, Object>) existing
        }
        if (node.containsKey(full.last())) throw new IllegalStateException("Key '${display(full)}' is written twice")
        node[full.last()] = copy(value)
    }

    private static String literalKey(String key) {
        if (key == null || key.isBlank()) throw new IllegalArgumentException('A key must not be blank')
        key
    }

    private static List<String> segments(String dotted) {
        if (dotted == null) throw new IllegalArgumentException('A path must not be null')
        List<String> parts = Arrays.asList(dotted.split('\\.', -1))
        if (parts.any { String part -> part.isBlank() }) throw new IllegalArgumentException("Path '$dotted' has a blank segment")
        parts
    }

    // Literal keys may contain dots or slashes, so quote those segments to keep the path unambiguous.
    private static String display(List<String> path) {
        List<String> shown = []
        for (String s : path) shown.add(s.contains('.') || s.contains('/') || s.contains(' ') ? '"' + s + '"' : s)
        shown.join('.')
    }

    private static Object copy(Object value) {
        if (value instanceof Map) {
            Map<Object, Object> copied = new LinkedHashMap<>()
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) copied.put(entry.key, copy(entry.value))
            return copied
        }
        if (value instanceof List) {
            List<Object> copied = new ArrayList<>()
            for (Object item : (List<?>) value) copied.add(copy(item))
            return copied
        }
        value
    }
}
