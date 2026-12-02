// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution

/** Intrinsic declaration uniqueness; physical ZIP checks remain in ProductArchive. */
final class DescriptorPaths {
    static void unique(List<String> paths) {
        Set<String> names = new HashSet<>()
        Map<String, String> spellings = [:]
        paths.each { name ->
            ProductPaths.safePath(name, false)
            assert names.add(name.toLowerCase(Locale.ROOT)): 'Duplicate/aliased declared path: ' + name
            for (def path = java.nio.file.Path.of(name); path != null; path = path.parent) {
                String spelling = path.toString()
                String previous = spellings.putIfAbsent(spelling.toLowerCase(Locale.ROOT), spelling)
                assert previous == null || previous == spelling: 'Aliased declared parent path: ' + name
            }
        }
    }
}
