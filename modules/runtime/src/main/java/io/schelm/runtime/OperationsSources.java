// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import java.io.File;
import java.util.List;

/** Selected checkout files, with fragment aliases resolved by the Operations plan. */
public record OperationsSources(File environment, File overlay, List<Fragment> shared, List<Fragment> stage) {
    public OperationsSources {
        shared = List.copyOf(shared);
        stage = List.copyOf(stage);
    }

    public record ReplacementSource(File file, List<String> members) {
        public ReplacementSource { members = List.copyOf(members); }
    }

    public record Fragment(File source, String alias, String key, List<String> replaces, ReplacementSource replacementSource) {
        public Fragment { replaces = List.copyOf(replaces); }
        public Fragment(File source, String alias, String key, List<String> replaces) {
            this(source, alias, key, replaces, null);
        }
    }
}
