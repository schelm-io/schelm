// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.klum.ast.Required;
import com.blackbuild.klum.ast.Validate;

/** Foreign declaration metadata: javac does not apply Klum's Groovy compiler transformation/checks. */
final class NonmatchingValidationDeclarations {
    @Required(value = "first declaration", level = Validate.Level.WARNING)
    @Validate(message = "second declaration", level = Validate.Level.ERROR)
    String value;
}
