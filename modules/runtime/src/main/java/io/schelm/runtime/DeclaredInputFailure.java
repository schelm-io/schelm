// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import java.io.File;
import java.util.List;

/** Fixed declaration/source context around the original decoder or Schema failure. */
public final class DeclaredInputFailure extends RuntimeException {
    public enum Kind { UNKNOWN_SELECTION, REQUIRED_SELECTION, SOURCE_SELECTION, FORMAT, SOURCE_ACCESS, CONSTRUCTION }
    private final Kind kind;
    private final String name, source;
    private final List<String> allowed;
    public DeclaredInputFailure(Kind kind, String name, File source, Throwable cause) {
        this(kind, name, source, List.of(), cause);
    }
    public DeclaredInputFailure(Kind kind, String name, File source, List<String> allowed, Throwable cause) {
        super("Cannot construct declared checkout input", cause);
        this.kind = kind;
        this.name = name; this.source = source == null ? null : source.getAbsolutePath();
        this.allowed = List.copyOf(allowed);
    }
    public Kind kind() { return kind; }
    public String name() { return name; }
    public String source() { return source; }
    public List<String> allowed() { return allowed; }
}
