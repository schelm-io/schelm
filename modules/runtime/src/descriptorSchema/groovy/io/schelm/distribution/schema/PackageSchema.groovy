// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import io.schelm.distribution.DescriptorPaths
import com.blackbuild.klum.ast.DSL
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import com.fasterxml.jackson.annotation.JsonInclude
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/**
 * Trusted ScHelm-owned outer compiled Package contract. Referenced types are names,
 * never classes to load. Intrinsic relationships are validated here; physical
 * membership, integrity and defining-artifact checks belong to ProductArchive.
 */
@DSL
@JsonPropertyOrder(['format', 'representation', 'runtime', 'kind', 'id', 'version', 'jars', 'roots', 'inputs', 'preparation', 'renderer', 'targets', 'requiresContracts', 'providesContracts', 'scripts'])
class PackageSchema {
    /** Descriptor format understood by this runtime. */
    @Required @Struct.Required @Pattern(regexp = '1') String format
    /** Only finished compiled products enter consumption. */
    @Required @Struct.Required @Pattern(regexp = 'compiled') String representation
    /** Required ScHelm runtime contract. */
    @Required @Struct.Required @Pattern(regexp = '1') String runtime
    /** Logical product role, independent of its locator. */
    @Required @Struct.Required PackageKind kind
    /** Logical product identity. No surrounding whitespace. */
    @Required @Struct.Required @Pattern(regexp = '\\S(?:[\\s\\S]*\\S)?') String id
    /** Producer version, independent of archive content pins. */
    @Required @Struct.Required @Pattern(regexp = '\\S(?:[\\s\\S]*\\S)?') String version
    /** Ordered unique lib/*.jar members; original JAR bytes are preserved. */
    @Struct.Required @Size(min = 1) List<String> jars
    /** Concrete Model roots and their exact defining JARs. */
    @Required @Struct.Required RootDeclarations roots
    /** Named standalone checkout data; Application-only. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    Map<String, InputDeclaration> inputs
    /** Preparation mode and selected views for an Application Package. */
    PreparationDeclaration preparation
    /** Application renderer implementation and exact defining JAR. */
    RendererDeclaration renderer
    /** Optional target class names mapped to their defining members. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    List<TargetDeclaration> targets
    /** Shared main JARs needed by this Application. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    Map<String, ContractRequirement> requiresContracts
    /** Shared main JARs carried by this Operations Package. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    Map<String, ContractOffer> providesContracts
    /** Authoritative outer renderer text, ordered independently of ZIP order. */
    ScriptDeclaration scripts

    @Validate
    void intrinsicContract() {
        assert !id.isBlank() && id == id.trim(): 'Invalid Package id'
        assert !version.isBlank() && version == version.trim(): 'Invalid Package version'
        DescriptorPaths.unique(jars)
        assert jars.every { it ==~ /lib\/[A-Za-z0-9][A-Za-z0-9._+-]*\.jar/ }: 'Expected declared lib/*.jar membership'
        if (kind == PackageKind.APPLICATION) {
            assert roots.application != null && renderer != null: 'Application requires application root and renderer'
            assert roots.environment == null && roots.fragments.isEmpty() && providesContracts.isEmpty(): 'Application cannot declare Operations roots or contract offers'
            assert preparation != null: 'Application requires explicit preparation mode'
            if (renderer.script != null) {
                assert !targets.isEmpty(): 'Script renderer requires declared targets'
                assert scripts != null && !scripts.entries.isEmpty(): 'Script renderer requires declared Scripts'
            } else {
                assert targets.isEmpty(): 'Targets require the Script renderer'
            }
        } else {
            assert roots.environment != null: 'Operations Package requires environment root'
            assert inputs.isEmpty() && roots.application == null && preparation == null && renderer == null && targets.isEmpty() && requiresContracts.isEmpty() && scripts == null:
                'Operations Package cannot declare Application/preparation/renderer/target/requirement/Script roles'
        }
        def types = targets.collectMany { it.types }
        assert types.size() == types.toSet().size(): 'Duplicate target types across groups'
        def owners = targets*.jar
        assert owners.size() == owners.toSet().size(): 'Duplicate target owner group'
        owners.each { assert jars.contains(it): 'Target owner is not a declared member: ' + it }
        ([roots.application?.jar, roots.environment?.jar, preparation?.jar, renderer?.jar] + (preparation?.views ?: [])*.jar + inputs.values()*.jar + roots.fragments.values()*.jar + providesContracts.values()*.jar).findAll { it != null }.each {
            assert jars.contains(it): 'Role jar is not a declared member: ' + it
        }
    }
}
