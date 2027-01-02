// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Size

/** Registers the targets and defines execution policy for one GitOps checkout. */
@DSL
class GitOpsRepository {
    Map<String, RegisteredDeployment> deployments
    Map<String, RegisteredOperations> operationsProjects
    Map<String, RegisteredScope> scopes
    Map<String, RegisteredRelease> releases
    /** Grants indexed by Operations context, deployment ID and stage. */
    @Struct.RawData Map<String, Object> applicationOperations

    @Struct.Required @Size(min = 1)
    Map<String, RepositoryStage> stages
    String activeStage
    String defaultDeployment
    String lockDirectory = 'locks'

    @Validate
    void validDefaults() {
        assert activeStage == null || stages.containsKey(activeStage): 'activeStage must name a configured stage'
    }

    static boolean validName(String name) {
        name ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/
    }
}

@DSL
class RegisteredRelease {
    @Key String name
    @MandatoryInput String selection
    @Struct.Required @Size(min = 1)
    List<String> members

    @Validate
    void validName() {
        assert GitOpsRepository.validName(name): 'Invalid release name'
    }
}

@DSL
class ApplicationOperationsGrant {
    @MandatoryInput String sourceRoot
    Boolean additions
    Boolean replacements
    Boolean assignments
    List<String> replaceHandles
}

@DSL
class RegisteredDeployment {
    @Key String name
    @MandatoryInput String descriptor
    @MandatoryInput String operationsContext
    String scope
    Map<String, String> assignments
    /** When supplied, only these repository Stages may select this deployment. */
    List<String> eligibleStages

    @Validate
    void validName() {
        assert GitOpsRepository.validName(name): 'Invalid deployment name'
    }
}

@DSL
class RegisteredScope {
    @Key String name
    String parent
    String defaults

    @Validate
    void validName() {
        assert GitOpsRepository.validName(name): 'Invalid scope name'
    }
}

@DSL
class RegisteredOperations {
    @Key String name
    @MandatoryInput String project
    String profile = 'default'
    String sourceRoot

    @Validate
    void validNames() {
        assert GitOpsRepository.validName(name): 'Invalid Operations context name'
        assert GitOpsRepository.validName(profile): 'Invalid Operations profile name'
    }
}

@DSL
class RepositoryStage {
    @Key String name
    @Struct.Required
    Boolean production
    LockMode lock

    @Validate
    void validPolicy() {
        assert GitOpsRepository.validName(name): 'Invalid stage name'
        assert production != null: 'Select whether this stage is production'
        assert !production || lock != LockMode.OPTIONAL: 'Production requires a lock'
    }

    LockMode effectiveLock() {
        lock ?: (production ? LockMode.REQUIRED : LockMode.OPTIONAL)
    }
}

enum LockMode {
    @Struct.Name('required') REQUIRED,
    @Struct.Name('optional') OPTIONAL
}
