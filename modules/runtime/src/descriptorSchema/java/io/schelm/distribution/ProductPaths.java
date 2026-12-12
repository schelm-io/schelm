// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

/** Shared intrinsic path spelling policy for descriptors and physical ZIP members. */
public final class ProductPaths {
    private ProductPaths() {}
    private static final int MAX_PATH_LENGTH = 1024, MAX_PATH_SEGMENTS = 32;
    private static IllegalArgumentException invalid(String reason, String name) { return new IllegalArgumentException(reason + ": " + name); }
    // The length and depth checks cap the regex input at 1024 characters and 32 segments.
    @SuppressWarnings("java:S5998")
    public static void safePath(String name, boolean directory) {
        String path = directory && name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        if (path.length() > MAX_PATH_LENGTH || path.chars().filter(c -> c == '/').count() >= MAX_PATH_SEGMENTS)
            throw invalid("Excessive archive path length/depth", name);
        if (!path.matches("[A-Za-z0-9_.+-]+(?:/[A-Za-z0-9_.+-]+)*")) throw invalid("Unsafe archive path", name);
        for (String part : path.split("/"))
            if (part.equals(".") || part.equals("..") || part.endsWith(".") || part.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?"))
                throw new IllegalArgumentException("Unsafe/aliased archive path: " + name);
    }
}
