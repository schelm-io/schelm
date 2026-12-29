// SPDX-License-Identifier: Apache-2.0
package records.supplier;

import com.blackbuild.annodocimal.annotations.InlineJavadocs;
import io.schelm.api.KafkaFacts;
import io.schelm.binding.Requires;
import records.AuditFacts;

@InlineJavadocs
public final class RecordsSelection {
    /**
     * @param database Database selected by the primary Records Model.
     */
    public RecordsSelection(@Requires("unrelated") KafkaFacts auxiliary,
                            @Requires(from = "publicationKey") AuditFacts database) {
        if (Boolean.getBoolean("schelm.qualify.noSelectedConstruction")) {
            throw new AssertionError("Inspection constructed a selected view");
        }
    }
}
