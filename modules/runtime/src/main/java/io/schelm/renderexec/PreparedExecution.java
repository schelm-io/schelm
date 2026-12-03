// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import io.schelm.renderplan.FileRenderer;
import java.util.Map;

/** Reusable prepared definition that instantiates an executable with fresh invocation bindings. */
@FunctionalInterface
public interface PreparedExecution extends FileRenderer.PreparedUnit {
    EntryExecution instantiate(Map<String, Object> bindings) throws Exception;
}
