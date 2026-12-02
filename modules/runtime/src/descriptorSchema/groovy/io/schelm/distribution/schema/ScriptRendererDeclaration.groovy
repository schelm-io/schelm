// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Validate
import io.schelm.distribution.DescriptorPaths

/** One explicit YAML bundle containing every contribution in ledger order. */
@DSL
class ScriptRendererDeclaration {
    String bundle = 'application.yaml'
    @Validate void safeBundle() {
        assert bundle != null && !bundle.isBlank(): 'Script renderer bundle must not be blank'
        DescriptorPaths.unique([bundle])
        assert bundle ==~ /[A-Za-z0-9_-]+(?:[.][A-Za-z0-9_-]+)*(?:\/[A-Za-z0-9_-]+(?:[.][A-Za-z0-9_-]+)*)*[.]ya?ml/:
            'Expected a safe relative .yaml/.yml bundle path'
    }
}
