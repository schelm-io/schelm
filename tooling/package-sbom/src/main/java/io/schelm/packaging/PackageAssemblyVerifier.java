// SPDX-License-Identifier: Apache-2.0
package io.schelm.packaging;

import io.schelm.distribution.ProductArchive;
import io.schelm.distribution.ProductDescriptor;
import io.schelm.distribution.ArtifactCoordinate;
import io.schelm.runtime.OperationsContracts;
import io.schelm.runtime.PackageRendererLoader;
import io.schelm.runtime.SelectedPreparation;

import java.io.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.security.MessageDigest;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Producer comparisons supplement the production single-product preflight; they do not reimplement it. */
public final class PackageAssemblyVerifier {

    public static void main(String[] args) throws Exception {
        Path product = Path.of(args[0]);
        // Run the consumer's bounded production path before opening the product
        // for original-input comparisons. No locator, checkout or Model is used.
        ProductArchive.validate(product);
        if (Files.mismatch(product, Path.of(args[1])) != -1)
            throw new IllegalStateException("Repeated final assembly differs: " + product);
        Map<String, byte[]> contents = zipEntries(product);
        ProductDescriptor descriptor = ProductDescriptor.read(contents.get(ProductDescriptor.PATH), product.toString());
        // Producer authoring declarations are optional for rendering, but every
        // explicitly claimed resource must exist in its exact finished owner.
        for (var root : descriptor.authoringDeclarations()) {
            if (root == null || root.getSchemas().isEmpty()) continue;
            Set<String> resources = new HashSet<>();
            try (var jar = new ZipInputStream(new ByteArrayInputStream(contents.get(root.getJar())))) {
                for (var entry = jar.getNextEntry(); entry != null; entry = jar.getNextEntry())
                    if (!entry.isDirectory()) resources.add(entry.getName());
            }
            for (String name : root.getSchemas())
                if (!resources.contains(io.schelm.distribution.PackagedSchemas.PREFIX + name))
                    throw new IllegalStateException("Missing declared schema in its owning JAR: " + root.getJar() + " / " + name);
        }
        Set<String> actualJars = new HashSet<>(), actualText = new HashSet<>();
        Set<String> bundledClasses = new HashSet<>(), providedClasses = new HashSet<>();
        Map<String, Path> contracts = new HashMap<>();
        Map<String, Path> bundled = new HashMap<>();
        List<Path> classpath = new ArrayList<>();
        String mode = "";
        Path renderDirectory = null;
        for (int i = 3; i < args.length; i++) {
            if (args[i].startsWith("--")) { mode = args[i]; continue; }
            Path input = Path.of(args[i]);
            if (mode.equals("--render")) {
                renderDirectory = input;
                try (var paths = Files.walk(input)) {
                    for (Path file : paths.filter(Files::isRegularFile).toList()) {
                        String name = "render/" + input.relativize(file).toString().replace(File.separatorChar, '/');
                        if (!Arrays.equals(Files.readAllBytes(file), contents.get(name)))
                            throw new IllegalStateException("Package render text changed: " + name);
                        actualText.add(name);
                    }
                }
                continue;
            }
            if (mode.equals("--bundled")) {
                String member = "lib/" + input.getFileName();
                if (!actualJars.add(member)) throw new IllegalStateException("Ambiguous bundled JAR name: " + member);
                bundled.put(member, input);
                if (!Arrays.equals(Files.readAllBytes(input), contents.get(member)))
                    throw new IllegalStateException("Bundled JAR bytes changed: " + member);
                bundledClasses.addAll(classes(input));
            } else if (mode.equals("--provided") || mode.equals("--contract")) {
                providedClasses.addAll(classes(input));
                if (mode.equals("--contract") && contracts.putIfAbsent(input.getFileName().toString(), input) != null)
                    throw new IllegalStateException("Ambiguous shared contract JAR filename");
            }
            classpath.add(input);
        }
        Set<String> required = new HashSet<>();
        for (var entry : descriptor.requiresContracts().entrySet()) {
            var requirement = entry.getValue();
            String filename = ArtifactCoordinate.parse(requirement.getArtifact()).fileName("jar");
            Path input = contracts.get(filename);
            if (input == null || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(Files.readAllBytes(input))).equals(requirement.getSha256()))
                throw new IllegalStateException("Compiled-against contract JAR differs for " + entry.getKey());
            var classEntries = classes(input);
            for (String anchor : requirement.getTypes()) if (!classEntries.contains(anchor.replace('.', '/') + ".class"))
                throw new IllegalStateException("Missing compiled-against contract anchor: " + anchor);
            required.add(filename);
        }
        if (!required.equals(contracts.keySet()))
            throw new IllegalStateException("Shared contract inputs differ from the descriptor");
        if (!new HashSet<>(descriptor.jars()).equals(actualJars))
            throw new IllegalStateException("Declared JARs differ from selected bundled closure");
        for (String name : bundledClasses) if (providedClasses.contains(name))
            throw new IllegalStateException("Bundled provided class " + name);
        verifyPreparation(descriptor, bundled, contracts, classpath);
        Set<String> declaredText = new HashSet<>();
        for (var names : List.of(descriptor.scriptEntries(), descriptor.scriptHelpers()))
            for (String name : names) declaredText.add(descriptor.scriptDirectory() + "/" + name);
        if (!declaredText.equals(actualText))
            throw new IllegalStateException("Declared render text differs from supplied authoritative text");
        ProductSbom.verify(product, ProductSbom.readEvidence(Path.of(args[2])), renderDirectory);
        System.out.println("Qualified production ZIP preflight, original selected JAR/text bytes, product SBOM, provided exclusions and repeat assembly: " + product);
    }

    private static void verifyPreparation(ProductDescriptor descriptor, Map<String, Path> bundled, Map<String, Path> contracts,
            List<Path> classpath) throws Exception {
        if (descriptor.preparationViews().isEmpty()) return;
        var urls = new ArrayList<URL>();
        for (Path jar : classpath) urls.add(jar.toUri().toURL());
        try (var loader = new URLClassLoader(urls.toArray(URL[]::new), PackageAssemblyVerifier.class.getClassLoader())) {
            Class<?> application = Class.forName(descriptor.applicationType(), false, loader);
            PackageRendererLoader.requireRootSource(application, bundled.get(descriptor.roleJar("applicationJar")), "applicationJar");
            var admitted = new HashSet<Class<?>>();
            for (var requirement : descriptor.requiresContracts().values()) {
                Path owner = contracts.get(ArtifactCoordinate.parse(requirement.getArtifact()).fileName("jar"));
                for (String type : requirement.getTypes()) {
                    var anchor = Class.forName(type, false, loader);
                    PackageRendererLoader.requireRootSource(anchor, owner, "requiresContracts");
                    admitted.add(anchor);
                }
            }
            SelectedPreparation.admit(descriptor, bundled::get, application, loader,
                    type -> OperationsContracts.isEngineApi(type) || admitted.contains(type));
        }
    }

    private static Map<String, byte[]> zipEntries(Path path) throws IOException {
        Map<String, byte[]> result = new HashMap<>();
        try (ZipFile zip = new ZipFile(path.toFile())) {
            for (var entry : Collections.list(zip.entries())) {
                if (entry.isDirectory()) continue;
                try (InputStream stream = zip.getInputStream(entry)) { result.put(entry.getName(), stream.readAllBytes()); }
            }
        }
        return result;
    }
    private static Set<String> classes(Path path) throws IOException {
        Set<String> result = new HashSet<>();
        try (ZipFile zip = new ZipFile(path.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.endsWith(".class")) result.add(name);
            }
        }
        return result;
    }
}
