// SPDX-License-Identifier: Apache-2.0
package io.schelm.distribution.schema

import com.blackbuild.klum.ast.DSL
import com.fasterxml.jackson.annotation.JsonPropertyOrder
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

/** One concrete JVM type name as data, owned by exactly one declared JAR. */
@DSL
@JsonPropertyOrder(['type', 'jar'])
abstract class TypeDeclaration {
    /** Fully qualified class name; never evaluated during descriptor construction. */
    @Required @Struct.Required @Pattern(regexp = '[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)+') String type
    /** Exact lib member defining this type; must occur in the Package's jars. */
    @Required @Struct.Required @Pattern(regexp = 'lib/[A-Za-z0-9][A-Za-z0-9._+-]*\\.jar') String jar
    /** Flat resources beneath META-INF/schelm/json-schema in this defining JAR. */
    List<String> schemas

    @Validate void schemaNames() {
        assert schemas.every { it ==~ /[A-Za-z0-9_$][A-Za-z0-9._$+-]*\.schema\.json/ }: 'Expected flat packaged schema filenames'
        assert schemas*.toLowerCase(Locale.ROOT).unique().size() == schemas.size(): 'Conflicting schema filenames'
    }
}
