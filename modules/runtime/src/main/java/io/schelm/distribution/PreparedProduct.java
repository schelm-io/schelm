// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution;

import io.schelm.api.PackageMetadata;
import java.io.File;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

/** Verified, completely materialized data; classloading receives only declared member JARs. */
public record PreparedProduct(ProductDescriptor descriptor, Path directory, String source, Map<String, String> memberDigests,
                              String archiveSha256) {
    public PreparedProduct {
        memberDigests = Map.copyOf(memberDigests);
    }
    public PreparedProduct(ProductDescriptor descriptor, Path directory, String source, Map<String, String> memberDigests) {
        this(descriptor, directory, source, memberDigests, null);
    }
    public PackageMetadata metadata() { return descriptor.metadata(); }
    public List<File> jars() { return descriptor.jars().stream().map(n -> directory.resolve(n).toFile()).toList(); }
    public Path role(String key) {
        String name = descriptor.roleJar(key);
        return name == null ? null : directory.resolve(name);
    }
    public Map<String, Path> targetOwners() {
        var owners = new LinkedHashMap<String, Path>();
        descriptor.targetOwners().forEach((type, member) -> owners.put(type, directory.resolve(member)));
        return Collections.unmodifiableMap(owners);
    }
    public Path scriptDirectory() { return descriptor.scriptDirectory() == null ? null : directory.resolve(descriptor.scriptDirectory()); }
    public List<String> scriptEntries() { return descriptor.scriptEntries(); }
    public List<String> scriptHelpers() { return descriptor.scriptHelpers(); }
}
