// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

/** Trusted renderer preparation only. Execution/bindings/output contracts belong to later slices. */
@FunctionalInterface
public interface FileRenderer {
    PreparedUnit prepare(InputSnapshot entry, PreparationContext context) throws Exception;

    /** Renderer-owned prepared state; this slice intentionally defines no execution method. */
    interface PreparedUnit {}
}
