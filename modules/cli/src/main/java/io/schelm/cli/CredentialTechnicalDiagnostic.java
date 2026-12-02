// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import io.schelm.distribution.CredentialFailure;
import java.io.PrintWriter;
import java.util.*;

/** Technical projection at the credential ownership boundary, never a value/token redactor. */
public final class CredentialTechnicalDiagnostic {
    private CredentialTechnicalDiagnostic() {}
    private static final int MAX_NODES = 128, MAX_FRAMES = 32;

    /** Only the existing verification-advice projection needs this additional message admission. */
    public static boolean permitsVerificationAdvice(Throwable original, io.schelm.distribution.PackageVerificationException verification) {
        var graph = inspect(original);
        return !graph.truncated() && graph.indices().containsKey(verification) && !graph.sensitive().contains(verification);
    }

    private record Inspection(List<Throwable> nodes, IdentityHashMap<Throwable, Integer> indices,
                              IdentityHashMap<Throwable, List<Throwable>> edges, Set<Throwable> sensitive, boolean truncated) {}

    private static Inspection inspect(Throwable failure) {
        var nodes = new ArrayList<Throwable>();
        var indices = new IdentityHashMap<Throwable, Integer>();
        var edges = new IdentityHashMap<Throwable, List<Throwable>>();
        nodes.add(failure); indices.put(failure, 0);
        boolean truncated = false;
        for (int i = 0; i < nodes.size(); i++) {
            Throwable item = nodes.get(i);
            var children = new ArrayList<Throwable>();
            if (item.getCause() != null) children.add(item.getCause());
            // Throwable returns an array copy; retain original objects and order, without mutation.
            Throwable[] suppressed = item.getSuppressed();
            for (int j = 0; j < Math.min(suppressed.length, MAX_NODES); j++) children.add(suppressed[j]);
            if (suppressed.length > MAX_NODES) truncated = true;
            edges.put(item, children);
            for (Throwable child : children) if (!indices.containsKey(child)) {
                if (nodes.size() == MAX_NODES) { truncated = true; continue; }
                indices.put(child, nodes.size()); nodes.add(child);
            }
        }
        Set<Throwable> sensitive = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable item : nodes) if (item instanceof CredentialFailure) sensitive.add(item);
        // All descendants of a credential boundary are credential-owned, including suppressed branches.
        boolean changed;
        do {
            changed = false;
            for (Throwable item : nodes) if (sensitive.contains(item))
                for (Throwable child : edges.get(item)) changed |= sensitive.add(child);
        } while (changed);
        // Ancestors can copy cause messages (e.g. CompletionException(Throwable)). Do not print those messages either.
        do {
            changed = false;
            for (Throwable item : nodes) if (edges.get(item).stream().anyMatch(sensitive::contains)) changed |= sensitive.add(item);
        } while (changed);
        return new Inspection(nodes, indices, edges, sensitive, truncated);
    }

    public static void print(Throwable failure, PrintWriter err) {
        var graph = inspect(failure);
        var nodes = graph.nodes();
        var indices = graph.indices();
        var edges = graph.edges();
        var sensitive = graph.sensitive();
        boolean truncated = graph.truncated();
        if (sensitive.isEmpty() && !truncated) {
            failure.printStackTrace(err); // Complete graph proven outside this narrow ownership policy.
            return;
        }
        // An incomplete graph cannot prove any message safe. Never fall back to raw recursive printing.
        var output = new TechnicalOutput(err);
        var view = new PrintWriter(output);
        view.println("schelm: bounded credential technical details; owned messages omitted");
        for (Throwable item : nodes) {
            int index = indices.get(item);
            view.print("exception[" + index + "] " + bounded(item.getClass().getName()));
            if (!truncated && !sensitive.contains(item)) view.print(": " + bounded(item.getMessage()));
            view.println();
            StackTraceElement[] frames = item.getStackTrace();
            for (int i = 0; i < Math.min(frames.length, MAX_FRAMES); i++) {
                StackTraceElement frame = frames[i];
                // Never call throwable/frame toString; frame projection contains no exception messages.
                view.println("  at " + bounded(frame.getClassName()) + "." + bounded(frame.getMethodName())
                        + "(" + bounded(frame.getFileName()) + ":" + frame.getLineNumber() + ")");
            }
            if (frames.length > MAX_FRAMES) view.println("  [frames truncated]");
            for (Throwable child : edges.get(item)) {
                Integer target = indices.get(child);
                view.println("  " + (child == item.getCause() ? "cause" : "suppressed") + " -> "
                        + (target == null ? "[graph truncated]" : "exception[" + target + "]"));
            }
        }
        if (truncated) view.println("[graph truncated; all messages omitted]");
        view.flush();
        if (output.truncated) err.println("[technical output truncated; no raw fallback]");
    }

    private static final class TechnicalOutput extends java.io.Writer {
        private final PrintWriter target;
        private int remaining = 65536;
        private boolean truncated;
        TechnicalOutput(PrintWriter target) { this.target = target; }
        @Override public void write(char[] text, int offset, int length) {
            int count = Math.min(length, remaining);
            target.write(text, offset, count);
            remaining -= count;
            truncated |= count < length;
        }
        @Override public void flush() { target.flush(); }
        @Override public void close() { flush(); }
    }

    private static String bounded(String value) {
        if (value == null) return "";
        var out = new StringBuilder();
        value.codePoints().limit(256).forEach(c -> {
            if (Character.isISOControl(c)) out.append(String.format("\\u%04x", c)); else out.appendCodePoint(c);
        });
        return out.toString();
    }
}
