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

    public record Fragment(File source, String alias, String key, List<String> replaces) {
        public Fragment { replaces = List.copyOf(replaces); }
    }
}
