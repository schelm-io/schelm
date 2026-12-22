// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets.yaml;

import io.schelm.renderexec.ContributionContent;
import io.schelm.targets.TargetWire;
import java.io.IOException;
import java.util.List;

/** Serializes only the generated selected wire contract into finished contributions. */
public final class TargetYamlBackend {
    public List<ContributionContent> render(Object target) throws IOException {
        return List.of(new ContributionContent(ManifestYaml.dump(TargetWire.resourceDocument(target)), "application/yaml"));
    }

    /** Serializes a tree built without a target class; the same emitter and media type as typed targets. */
    public List<ContributionContent> renderTree(java.util.Map<String, Object> tree) {
        return List.of(new ContributionContent(ManifestYaml.dump(tree), "application/yaml"));
    }
}
