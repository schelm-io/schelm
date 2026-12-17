// SPDX-License-Identifier: Apache-2.0
package io.schelm.gradle;

import org.gradle.api.GradleException;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class TargetArtifactRootsTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test public void readsOnlyDirectMarkersInStableOrderWithoutLoadingClasses() throws IOException {
        File artifact = temp.newFile("selected.jar");
        try (var jar = new ZipOutputStream(Files.newOutputStream(artifact.toPath()))) {
            entry(jar, "sample/Z.class", type("sample/Z", "unavailable/Base", true));
            entry(jar, "sample/Child.class", type("sample/Child", "sample/Z", false));
            entry(jar, "sample/A.class", type("sample/A", "unavailable/Base", true));
        }
        assertEquals(List.of("sample.A", "sample.Z"), TargetArtifactRoots.read(artifact, new TargetArtifactRoots.Budget()));
    }

    @Test public void helperOnlyJarContributesNoRoots() throws IOException {
        File artifact = temp.newFile("helper.jar");
        try (var jar = new ZipOutputStream(Files.newOutputStream(artifact.toPath()))) {
            entry(jar, "sample/Helper.class", type("sample/Helper", "java/lang/Object", false));
        }
        assertEquals(List.of(), TargetArtifactRoots.read(artifact, new TargetArtifactRoots.Budget()));
    }

    @Test public void failsWithTheEntryAndArtifactForMalformedBytecode() throws IOException {
        File artifact = temp.newFile("broken.jar");
        try (var jar = new ZipOutputStream(Files.newOutputStream(artifact.toPath()))) {
            entry(jar, "sample/Broken.class", new byte[] {1, 2});
        }
        var failure = assertThrows(GradleException.class, () -> TargetArtifactRoots.read(artifact, new TargetArtifactRoots.Budget()));
        assertTrue(failure.getMessage().contains("sample/Broken.class in broken.jar"));
    }

    @Test public void refusesOversizedArchivesBeforeReadingTheirContents() throws IOException {
        File artifact = temp.newFile("oversized.jar");
        try (var bytes = new RandomAccessFile(artifact, "rw")) {
            bytes.setLength(64L * 1024 * 1024 + 1);
        }
        var failure = assertThrows(GradleException.class, () -> TargetArtifactRoots.read(artifact, new TargetArtifactRoots.Budget()));
        assertTrue(failure.getMessage().contains("JAR exceeds Package size limit"));
    }

    @Test public void limitsTheCombinedEntryCountAcrossSelectedJars() throws IOException {
        var budget = new TargetArtifactRoots.Budget();
        for (String name : List.of("first.jar", "second.jar", "third.jar")) {
            File artifact = temp.newFile(name);
            try (var jar = new ZipOutputStream(Files.newOutputStream(artifact.toPath()))) {
                for (int i = 0; i < 11_000; i++) entry(jar, "resources/" + i, new byte[0]);
            }
            if (name.equals("third.jar")) {
                var failure = assertThrows(GradleException.class, () -> TargetArtifactRoots.read(artifact, budget));
                assertTrue(failure.getMessage().contains("Too many entries across selected target JARs"));
            } else {
                assertEquals(List.of(), TargetArtifactRoots.read(artifact, budget));
            }
        }
    }

    private static byte[] type(String name, String parent, boolean marked) {
        var writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, name, null, parent, null);
        if (marked) writer.visitAnnotation("Lio/schelm/targets/TargetResource;", true).visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void entry(ZipOutputStream jar, String name, byte[] bytes) throws IOException {
        jar.putNextEntry(new ZipEntry(name));
        jar.write(bytes);
        jar.closeEntry();
    }
}
