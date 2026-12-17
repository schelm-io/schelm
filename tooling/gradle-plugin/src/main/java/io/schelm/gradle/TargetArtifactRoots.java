// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;
import org.gradle.api.GradleException;

import java.io.File;
import java.io.IOException;
import java.util.TreeSet;
import java.util.List;
import java.util.zip.ZipFile;

/** Reads direct TargetResource markers in one selected original artifact, without classloading. */
final class TargetArtifactRoots {
    private static final String TARGET = "Lio/schelm/targets/TargetResource;";
    // Match the finished Package's per-JAR bounds.
    private static final int MAX_ENTRIES = 16_384;
    private static final int MAX_CLASS_BYTES = 64 * 1024 * 1024;
    private static final long MAX_CLASS_TOTAL = 128L * 1024 * 1024;

    static final class Budget {
        private int entries = 32_768;
        private long bytes = 256L * 1024 * 1024;

        void entries(int count, File artifact) {
            if (count > entries) throw invalid(artifact, "Too many entries across selected target JARs");
            entries -= count;
        }

        void bytes(long count, File artifact) {
            if (count > bytes) throw invalid(artifact, "Excessive class expansion across selected target JARs");
            bytes -= count;
        }
    }

    private TargetArtifactRoots() {}

    static List<String> read(File artifact, Budget budget) throws IOException {
        if (artifact.length() > MAX_CLASS_BYTES) throw invalid(artifact, "JAR exceeds Package size limit");
        var types = new TreeSet<String>();
        try (ZipFile jar = new ZipFile(artifact)) {
            if (jar.size() > MAX_ENTRIES) throw invalid(artifact, "Too many JAR entries");
            budget.entries(jar.size(), artifact);
            var entries = jar.stream().filter(entry -> entry.getName().endsWith(".class"))
                    .sorted(java.util.Comparator.comparing(java.util.zip.ZipEntry::getName)).toList();
            long remaining = MAX_CLASS_TOTAL;
            for (var entry : entries) {
                if (entry.getName().startsWith("META-INF/versions/"))
                    throw invalid(artifact, "Multi-release Package classes are unsupported: " + entry.getName());
                long size = entry.getSize();
                if (size < 0 || size > MAX_CLASS_BYTES || size > remaining)
                    throw invalid(artifact, "Excessive class expansion: " + entry.getName());
                budget.bytes(size, artifact);
                remaining -= size;
                try (var input = jar.getInputStream(entry)) {
                    byte[] bytes = input.readNBytes((int) size + 1);
                    if (bytes.length != size) throw invalid(artifact, "Incorrect class size: " + entry.getName());
                    ClassReader reader;
                    try {
                        reader = new ClassReader(bytes);
                        reader.accept(new ClassVisitor(Opcodes.ASM9) {
                            @Override public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                                if (TARGET.equals(descriptor)) {
                                    if (!visible) throw invalid(artifact, "Target marker must be runtime-visible: " + entry.getName());
                                    if (!entry.getName().equals(reader.getClassName() + ".class"))
                                        throw invalid(artifact, "Target class name differs from JAR entry: " + entry.getName());
                                    if ((reader.getAccess() & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE)) != 0)
                                        throw invalid(artifact, "Marked target must be concrete: " + reader.getClassName());
                                    if (!types.add(reader.getClassName().replace('/', '.')))
                                        throw invalid(artifact, "Duplicate target marker or class entry: " + entry.getName());
                                }
                                return null;
                            }
                        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    } catch (IllegalArgumentException | IndexOutOfBoundsException malformed) {
                        throw new GradleException("Cannot inspect " + entry.getName() + " in " + artifact.getName(), malformed);
                    }
                }
            }
        }
        return List.copyOf(types);
    }

    private static GradleException invalid(File artifact, String detail) {
        return new GradleException(artifact.getName() + ": " + detail);
    }
}
