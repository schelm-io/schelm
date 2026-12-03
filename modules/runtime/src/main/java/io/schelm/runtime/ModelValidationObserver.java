// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.klum.ast.runtime.validation.InstanceValidator;
import com.blackbuild.klum.ast.runtime.validation.KlumValidationResult;

/** Reporting-only participant in Klum's existing validation pass; never validates or reads Model values. */
public final class ModelValidationObserver implements InstanceValidator {
    @Override
    public void validateInstance(Object instance, KlumValidationResult result) {
        try {
            ModelValidationDiagnostics.observe(instance, result);
        } catch (Exception | LinkageError | AssertionError unavailable) {
            // Optional reporting must never change validation acceptance or the original failure.
        }
    }
}
