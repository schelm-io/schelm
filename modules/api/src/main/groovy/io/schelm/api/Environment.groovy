// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Key
import com.blackbuild.klum.ast.layer3.Cluster
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min

/**
 * Operator-owned coordinates and policy for one named deployment context.
 * Applications receive one concrete subtype rather than the provider that
 * constructs and selects Environments.
 *
 * <p>In ScHelm, an Environment gives semantic application requirements a
 * concrete meaning for one target context. It is not an operating-system
 * environment, a set of environment variables, a Spring Profile, a
 * Kubernetes Namespace, or the resolved DeploymentModel.</p>
 */
@DSL
abstract class Environment {
    /** Logical name used to select this Environment from its provider. */
    @Key String name

    /** Invocation-owned, already completed original Facts from selected Operations files. */
    @Field(FieldType.LINK)
    FactInventory externalFacts

    /** Registry prefix; application image identity and version have separate ownership. */
    String registryBasePath

    /** Operations overrides, indexed by Package identity; currently one Kafka Domain per application. */
    @Field(members = 'kafkaDeployment')
    Map<String, KafkaDeploymentInput> kafkaDeployments

    /** Concrete meanings of the semantic ResourceClass vocabulary. */
    @Field(members = 'resourceClass')
    Map<String, ResourceClassDefinition> resourceClasses

    /**
     * Layer 3 view over all concrete Fact fields declared by this Environment
     * type and its subclasses. Values remain the original Environment-owned
     * instances and are not copied into a second catalog.
     */
    @Cluster
    protected Map<String, Fact> getDirectFacts() { [:] }

    /** A root can nominate its authored group members for Fact registration. */
    protected Map<String, FactProvider> factGroups() { [:] }

    Map<String, Fact> getFacts() { factInventory(null).facts }

    FactInventory factInventory(String source, Map<String, String> memberSources = [:]) {
        List<FactEntry> entries = []
        getDirectFacts().each { key, fact ->
            if (fact != null) entries.add(new FactEntry(key, fact, [key]))
        }
        factGroups().each { member, group ->
            group?.factEntries()?.each { entry ->
                entries.add(new FactEntry(entry.key(), entry.fact(), [member] + entry.members()))
            }
        }
        externalFacts == null ? FactInventory.collect(source, entries) : externalFacts.withInline(source, entries, memberSources)
    }

    /**
     * Resolves an application-facing semantic ResourceClass to this
     * Environment's concrete operator definition.
     *
     * @throws IllegalArgumentException if this Environment does not define the
     * requested class
     */
    ResourceClassDefinition resolveResourceClass(ResourceClass resourceClass) {
        ResourceClassDefinition definition = resourceClasses[resourceClass.name()]
        if (definition == null) {
            throw new IllegalArgumentException(
                "Environment '$name' has no definition for ResourceClass.$resourceClass"
            )
        }
        definition
    }
}

/**
 * Concrete resource and runtime policy assigned to one semantic ResourceClass
 * in one Environment.
 */
@DSL
class ResourceClassDefinition {
    /** String form of the supplier-defined ResourceClass identifier. */
    @Key String resourceClass

    /** Kubernetes-style CPU quantity retained as input until a quantity type is selected. */
    String cpu

    /** Kubernetes-style memory quantity retained as input until a quantity type is selected. */
    String memory

    /** Optional upper memory boundary distinct from the normal allocation. */
    String maxMemory

    /** Optional logical node-selection value used by later deployment resolution. */
    String nodeSelector

    /** JVM runtime policy inputs derived independently from the application Workload. */
    JvmRuntimePolicy jvm
}

/**
 * Inputs for deriving JVM runtime settings from resolved resources.
 * These values are policy, not final {@code JAVA_OPTIONS} strings.
 */
@DSL
class JvmRuntimePolicy {
    /** Initial heap size as percentage of container memory. */
    @Min(0) @Max(100)
    Integer initialRamPercentage

    /** Maximum heap size as percentage of container memory. */
    @Min(0) @Max(100)
    Integer maxRamPercentage
}
