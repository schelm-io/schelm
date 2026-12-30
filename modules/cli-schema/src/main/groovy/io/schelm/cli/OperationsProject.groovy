// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Size

/** Project-owned Package profiles and the complete Environment file for each explicit stage. */
@DSL
class OperationsProject {
    String repository

    @Struct.Required @Size(min = 1)
    Map<String, OperatorProfile> operatorProfiles

    /** Explicit Environment and fragment plan per supported stage. */
    @Struct.Required @Size(min = 1)
    Map<String, OperationsStage> stages

    List<SharedOperationsFragment> shared
    List<OperationsRoute> routes
}

@DSL
class OperatorProfile {
    @Key String name

    @Required @Struct.Required @Struct.Name('package')
    PackageSelection selection

    @Validate
    void profileName() { assert name ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ }
}

@DSL
class OperationsStage {
    @Key String name

    @MandatoryInput String environment
    String overlay
    List<StageOperationsFragment> fragments

    @Validate
    void stageName() { assert name ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ }
}

@DSL
class SharedOperationsFragment {
    @MandatoryInput String path
    String key

    @Validate
    void rootKey() { assert key == null || !key.isBlank(): 'Fragment key must not be blank' }
}

@DSL
class StageOperationsFragment extends SharedOperationsFragment {
    List<String> replaces

    @Validate
    void replacementKeys() {
        assert replaces.every { it != null && !it.isBlank() }: 'Replacement keys must not be blank'
        assert replaces.toSet().size() == replaces.size(): 'Repeated replacement declaration'
    }
}

@DSL
class OperationsRoute {
    String fileName
    String suffix
    @MandatoryInput String root

    @Validate
    void routeShape() {
        assert (fileName == null) != (suffix == null): 'Route requires one fileName or suffix'
        assert root ==~ /[A-Za-z][A-Za-z0-9_-]*/: 'Expected fragment root alias'
        if (fileName != null) {
            assert fileName ==~ /[^\/\\\p{Cntrl}]+/ && !(fileName in ['.', '..']): 'Expected a literal basename'
        } else {
            assert suffix ==~ /(?:\.[A-Za-z0-9_-]+)+/: 'Expected a dot-delimited suffix'
        }
    }
}
