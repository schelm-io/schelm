// SPDX-License-Identifier: Apache-2.0
package io.schelm.artifact;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Objects;

/** Lexical portable paths only; no filesystem access or containment guarantee. */
public final class ArtifactPath {
    private ArtifactPath() {}
    public static String normalize(String path) {
        Objects.requireNonNull(path, "path");
        String portable = path.replace('\\', '/');
        if (portable.startsWith("/")) throw invalid(path);
        var segments = new ArrayDeque<String>();
        for (String segment : portable.split("/", -1)) {
            if (segment.isEmpty()) throw invalid(path);
            if (segment.equals(".")) continue;
            if (segment.equals("..")) {
                if (segments.isEmpty()) throw invalid(path);
                segments.removeLast();
                continue;
            }
            String stem = segment.split("\\.", 2)[0].toUpperCase(Locale.ROOT);
            if (!segment.matches("[A-Za-z0-9._-]+") || segment.endsWith(".")
                    || stem.matches("CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]")) throw invalid(path);
            segments.add(segment);
        }
        if (segments.isEmpty()) throw invalid(path);
        return String.join("/", segments);
    }
    public static String conflictKey(String path) { return normalize(path).toLowerCase(Locale.ROOT); }
    private static IllegalArgumentException invalid(String path) {
        return new IllegalArgumentException("Invalid portable relative artifact path: " + path);
    }
}
