// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets;

import java.util.List;
import java.util.Map;

/** Selects original entries from one object list in a projected resource child. */
@FunctionalInterface
public interface TargetWireProjection {
    /**
     * Called once per occurrence on an unannotated child of a declared resource root,
     * after its descendants are projected. The complete detached child tree is deeply
     * immutable. The path is its JSON Pointer.
     *
     * @return null to keep the child as projected, or a selection of original entries
     *         from one present object-list field
     */
    EntrySelection selectEntries(Map<String, Object> fields, String path);

    /**
     * The external wire field name and the original zero-based positions to retain.
     * TargetWire snapshots positions on return. They must be distinct, strictly
     * increasing and in range. An empty selection retains the field as an empty list.
     */
    record EntrySelection(String field, List<Integer> positions) {}
}
