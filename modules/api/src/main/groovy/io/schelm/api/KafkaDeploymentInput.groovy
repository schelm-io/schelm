// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.Required
import jakarta.validation.constraints.Pattern

/** Operations input for the single Kafka Domain of one application in this spike. */
@DSL
class KafkaDeploymentInput {
    /** Package identity; keeps overrides for applications sharing an Environment separate. */
    @Key String applicationId

    /** Optional exact identity instead of the Environment's user naming pattern. */
    @Pattern(regexp = '(?s).*\\P{javaWhitespace}.*', message = 'userName must not be blank')
    String userName

    /** Optional exact group identity instead of the Environment's group naming pattern. */
    @Pattern(regexp = '(?s).*\\P{javaWhitespace}.*', message = 'consumerGroupName must not be blank')
    String consumerGroupName

    /** Logical topic field to Kubernetes resource name; physical Kafka names use NamingStrategy. */
    Map<String, String> topicResourceNames

    /** Existing password reference when Operations provides SCRAM credentials. */
    SecretReference credentialSecret

    /** Additional metadata for the projected Kafka resources. */
    Map<String, String> labels
    Map<String, String> annotations
}

/** A reference to an existing Kubernetes Secret entry, never the secret value itself. */
@DSL
class SecretReference {
    @Required
    String name

    @Required
    String key
}
