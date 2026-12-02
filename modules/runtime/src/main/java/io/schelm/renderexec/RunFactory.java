// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

/** Constructs one value with access scoped to the entry making the request. */
@FunctionalInterface
public interface RunFactory<T> {
    T create(RunValues active) throws Exception;
}
