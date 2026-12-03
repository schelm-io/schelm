// SPDX-License-Identifier: Apache-2.0
package io.schelm.api;

/** Parser-owned source facts without source snippets or arbitrary parser messages. */
public final class StructuredInputProblem extends IllegalArgumentException {
    private final String source, pointer;
    private final int line, column;
    StructuredInputProblem(String message, String source, String pointer, int line, int column, Throwable cause) {
        super(message, cause);
        this.source = source; this.pointer = pointer; this.line = line; this.column = column;
    }
    public String source() { return source; }
    public String pointer() { return pointer; }
    public int line() { return line; }
    public int column() { return column; }
}
