// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/** One physical checkout root and the path rules for its authored and generated files. */
record CheckoutPaths(Path root, Path invocationRoot) {
    static final String CONFIG = "schelm-repo.yaml";

    static CheckoutPaths discover(Path anchor, Path explicitRoot) throws IOException {
        var path = explicitRoot == null ? anchor : explicitRoot;
        if (!Files.exists(path)) throw new NoSuchFileException(path.toString());
        var real = path.toRealPath();
        var directory = Files.isDirectory(real) ? real : real.getParent();
        Path git = nearest(directory, ".git");
        if (explicitRoot != null) {
            if (!Files.isDirectory(real) || git != null && !git.equals(real))
                throw new CheckoutProblem("--checkout must name the checkout root: " + path);
            return new CheckoutPaths(real, path);
        }
        Path root = git == null ? nearest(directory, CONFIG) : git;
        if (root == null) throw new CheckoutProblem("Cannot find " + CONFIG + " from " + path);
        for (Path dir = path; dir != null; dir = dir.getParent())
            if (Files.isDirectory(dir) && Files.isSameFile(dir, root)) return new CheckoutPaths(root, dir);
        return new CheckoutPaths(root, root);
    }

    /** Map the caller's spelling of the checkout root to the physical root without resolving child aliases. */
    Path invocationPath(Path path) {
        return path.startsWith(invocationRoot) ? root.resolve(invocationRoot.relativize(path)) : path;
    }

    private static Path nearest(Path from, String marker) {
        for (Path dir = from; dir != null; dir = dir.getParent())
            if (Files.exists(dir.resolve(marker), LinkOption.NOFOLLOW_LINKS)) return dir;
        return null;
    }

    Path local(String value) throws IOException {
        Path relative = Path.of(value);
        if (relative.isAbsolute() || value.isBlank() || value.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*"))
            throw new CheckoutProblem("Expected checkout-relative local path: " + value);
        for (Path component : relative)
            if (component.toString().equals(".."))
                throw new CheckoutProblem("Checkout input paths must not traverse parents: " + value);
        Path logical = root.resolve(relative).normalize();
        contained(logical);
        return logical;
    }

    void contained(Path logical) throws IOException {
        Path physical = RenderOutputPolicy.resolvedPath(logical);
        if (!logical.startsWith(root) || !physical.startsWith(root))
            throw new CheckoutProblem("Path is outside the checkout: " + logical);
        rejectNested(logical);
        if (!physical.equals(logical)) rejectNested(physical);
    }

    void ownPath(Path path) throws IOException {
        if (!path.startsWith(root))
            throw new CheckoutProblem("Path is outside the checkout: " + path);
        for (Path component = path; !component.equals(root); component = component.getParent())
            if (Files.isSymbolicLink(component))
                throw new CheckoutProblem("Path must use its own checkout location without symbolic links: " + component);
        contained(path);
        if (!RenderOutputPolicy.resolvedPath(path).equals(path))
            throw new CheckoutProblem("Path must use its own checkout location: " + path);
    }

    private void rejectNested(Path path) {
        for (Path dir = path; !dir.equals(root); dir = dir.getParent())
            if (Files.exists(dir.resolve(".git"), LinkOption.NOFOLLOW_LINKS))
                throw new CheckoutProblem("Path crosses a nested Git checkout: " + path);
    }

    static void protectNestedCheckout(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try (var entries = Files.walk(directory)) {
            var git = entries.filter(path -> path.getFileName().toString().equalsIgnoreCase(".git")).findFirst();
            if (git.isPresent())
                throw new CheckoutProblem("Output publication would replace a Git checkout: " + git.get().getParent());
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    static File requireInput(Path path) throws IOException {
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) throw new NoSuchFileException(path.toString());
        return path.toFile();
    }
}
