// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

/** Exact Maven-layout product coordinate. No ranges, classifiers, POM inference or snapshot indirection. */
public record ArtifactCoordinate(String group, String artifact, String version) {
    public ArtifactCoordinate {
        if (!part(group, true) || !part(artifact, false) || !part(version, false))
            throw new IllegalArgumentException("Expected exact group:artifact:version product coordinate");
    }
    private static boolean part(String text, boolean group) {
        return text != null && text.matches(group ? "[A-Za-z0-9_]+(?:[.-][A-Za-z0-9_]+)*" : "[A-Za-z0-9_]+(?:[.+-][A-Za-z0-9_]+)*");
    }
    public static ArtifactCoordinate parse(String value) {
        String[] parts = value.split(":", -1);
        if (parts.length != 3) throw new IllegalArgumentException("Expected exact group:artifact:version");
        return new ArtifactCoordinate(parts[0], parts[1], parts[2]);
    }
    public String module() { return group + ":" + artifact; }
    public String fileName(String extension) { return artifact + "-" + version + "." + extension; }
    public String repositoryPath(String extension) { return group.replace('.', '/') + "/" + artifact + "/" + version + "/" + fileName(extension); }
    @Override public String toString() { return module() + ":" + version; }
}
