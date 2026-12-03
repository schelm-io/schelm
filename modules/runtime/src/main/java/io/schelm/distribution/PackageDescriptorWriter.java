// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import java.nio.file.Files;
import java.nio.file.Path;

/** Tiny build-tool process bridge: data-only input -> trusted Schema -> deterministic package.yaml. */
public final class PackageDescriptorWriter {
    private PackageDescriptorWriter() {}
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected descriptor input and output paths");
        Path input = Path.of(args[0]), output = Path.of(args[1]);
        // Bound even build-tool input before allocating it; read() enforces the exact ceiling too.
        byte[] bytes;
        try (var stream = Files.newInputStream(input)) { bytes = stream.readNBytes(ProductArchive.MAX_DESCRIPTOR_BYTES + 1); }
        ProductDescriptor original = ProductDescriptor.read(bytes, input.toString());
        byte[] yaml = original.yaml();
        ProductDescriptor emitted = ProductDescriptor.read(yaml, output.toString());
        if (!original.toStruct().equals(emitted.toStruct()))
            throw new IllegalArgumentException("YAML emission changes descriptor values or sequence order: " + output);
        Files.createDirectories(output.toAbsolutePath().getParent());
        Files.write(output, yaml);
    }
}
