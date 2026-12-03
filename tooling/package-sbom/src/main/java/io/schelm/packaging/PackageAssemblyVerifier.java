// SPDX-License-Identifier: Apache-2.0
package io.schelm.packaging;

import io.schelm.distribution.ProductArchive;
import io.schelm.distribution.ProductDescriptor;
import io.schelm.packaging.ProductSbom;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Producer comparisons supplement the production single-product preflight; they do not reimplement it. */
public final class PackageAssemblyVerifier {
    private static final String THIN_DESCRIPTOR = "META-INF/schelm/package.properties";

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
        var roots = descriptor.schema().getRoots();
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
        if (descriptor.kind().equals("operator")) {
            try (var jar = new ZipInputStream(new ByteArrayInputStream(contents.get(descriptor.roleJar("environmentJar"))))) {
                for (var entry = jar.getNextEntry(); entry != null; entry = jar.getNextEntry()) if (entry.getName().equals(THIN_DESCRIPTOR)) {
                    Properties thin = properties(jar.readAllBytes());
                    if (!descriptor.id().equals(thin.getProperty("id")) || !descriptor.environmentType().equals(thin.getProperty("environmentType")))
                        throw new IllegalStateException("Operator thin id/environmentType differs from its outer product role");
                }
            }
        }
        Set<String> actualJars = new HashSet<>(), actualText = new HashSet<>();
        Set<String> bundledClasses = new HashSet<>(), providedClasses = new HashSet<>();
        List<Properties> operators = new ArrayList<>();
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
                if (!Arrays.equals(Files.readAllBytes(input), contents.get(member)))
                    throw new IllegalStateException("Bundled JAR bytes changed: " + member);
                bundledClasses.addAll(classes(input));
            } else if (mode.equals("--provided")) providedClasses.addAll(classes(input));
            else if (mode.equals("--operator")) {
                try (ZipFile zip = new ZipFile(input.toFile())) {
                    ZipEntry entry = zip.getEntry(THIN_DESCRIPTOR);
                    if (entry != null) try (InputStream stream = zip.getInputStream(entry)) {
                        Properties operator = properties(stream.readAllBytes());
                        String type = operator.getProperty("environmentType");
                        String resource = type == null ? null : type.replace('.', '/') + ".class";
                        ZipEntry defining = resource == null ? null : zip.getEntry(resource);
                        if (type == null || type.isBlank() || defining == null || defining.isDirectory() || !resource.equals(defining.getName()))
                            throw new IllegalStateException("Provided Operator environmentType is missing from its declaring compile JAR");
                        String version = operator.getProperty("version");
                        if (version == null || version.isBlank()) throw new IllegalStateException("Missing thin Operator compile-artifact version");
                        operators.add(operator);
                    }
                }
            }
        }
        if (!new HashSet<>(descriptor.jars()).equals(actualJars))
            throw new IllegalStateException("Declared JARs differ from selected bundled closure");
        for (String name : bundledClasses) if (providedClasses.contains(name))
            throw new IllegalStateException("Bundled provided class " + name);
        Set<String> declaredText = new HashSet<>();
        for (var names : List.of(descriptor.scriptEntries(), descriptor.scriptHelpers()))
            for (String name : names) declaredText.add(descriptor.scriptDirectory() + "/" + name);
        if (!declaredText.equals(actualText))
            throw new IllegalStateException("Declared render text differs from supplied authoritative text");
        if (operators.isEmpty()) {
            if (descriptor.operatorId() != null)
                throw new IllegalStateException("Declared Operator requirement has no providedOperator dependency");
        } else {
            if (operators.size() != 1) throw new IllegalStateException("Expected exactly one provided Operator Schema descriptor");
            Properties operator = operators.getFirst();
            if (!Objects.equals(operator.getProperty("id"), descriptor.operatorId()))
                throw new IllegalStateException("Provided Operator id differs from product requirement: " + operator.getProperty("id"));
            // Thin version identifies the original compile artifact, not the independently selected outer product.
            // Exact provided.operator.version is verified against that product by PackageResolver, unchanged.
        }
        ProductSbom.verify(product, ProductSbom.readEvidence(Path.of(args[2])), renderDirectory);
        System.out.println("Qualified production ZIP preflight, original selected JAR/text bytes, product SBOM, provided exclusions and repeat assembly: " + product);
    }

    private static Properties properties(byte[] content) throws IOException {
        Properties result = new Properties();
        result.load(new InputStreamReader(new ByteArrayInputStream(content), StandardCharsets.UTF_8));
        return result;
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
