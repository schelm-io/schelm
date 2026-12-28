// SPDX-License-Identifier: Apache-2.0
package com.blackbuild.klum.cli

import com.blackbuild.annodocimal.annotations.AnnoDoc
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Field
import com.blackbuild.klum.ast.FieldType
import com.blackbuild.klum.ast.Struct

@DSL
class CliAuthoringFixture {
    @Field(FieldType.PROTECTED) String received

    @AnnoDoc('Apply a nested note.\n\n@param value Note containing the text to apply.')
    @Field
    @CliOnly
    @Struct.Name('noteInput')
    void note(CliAuthoringNote value) {
        received = value.text
    }

    @CliSyntax(hidden = true) String hidden
    boolean confirmed = true
    @CliOnly String localCode

    String getComputed() { 'computed' }
    void arbitrary(String value) { throw new AssertionError(value) }
}

@DSL
class CliAuthoringNote {
    String text
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliAuthoringRoot {
    String tag
    List<String> features = ['schema']

    @CliScope('Shared inputs')
    CliAuthoringBundle bundle
}

@DSL
class CliAuthoringBundle {
    String output
}

@DSL
class CliInheritedFixture extends CliAuthoringFixture {
    @CliSyntax(noShortAlias = true) String choice
}

@DSL
@CliPolicy(options = CliSetting.DISABLED)
class CliExplicitOnlyFixture extends CliAuthoringFixture {
    @CliHelp('Explicit terminal wording.')
    @CliSyntax(options = ['--custom', '-x'])
    String renamed
}

@DSL
@CliPolicy(shortAliases = CliSetting.DISABLED)
class CliLongOnlyFixture {
    String label
}

@DSL
class CliCollidingAliases {
    String environment
    String endpoint
}

@DSL
class CliCollidingBundle {
    @CliSyntax(options = ['--overlap', '-o'])
    String other
}

@DSL
class CliCollidingHelp {
    String help
}

@DSL
class CliCollidingDiagnostics {
    @CliSyntax(options = ['--quiet'])
    String label
}

@DSL
class CliCollidingProperties extends CliAuthoringFixture {
    @Struct.Name('noteInput') String entry
}


@DSL
class CliUnsupportedSource {
    @CliOnly List<Integer> labels
}

@DSL
class CliBundleSource {
    @CliOnly @CliScope('Inputs') CliAuthoringBundle bundle
}

@DSL
@Struct.Naming(Struct.Naming.Profile.KEBAB_CASE)
class CliUnsupportedStructProfile {
    @CliOnly String noteText
}

@DSL
class CliUnsupportedOptionFixture {
    @CliSyntax(options = ['--replicas'])
    int replicas
}

@DSL
class CliUnsupportedPositionalFixture {
    @CliSyntax(position = 0)
    int replicas
}

@DSL
class CliUnsupportedOptOutFixture {
    @CliSyntax(hidden = true, options = ['--replicas'])
    int replicas
    int port
}

@DSL
class CliVariadicPositionFirst {
    @CliSyntax(position = 0)
    List<String> rest

    @CliSyntax(position = 1)
    String second
}

@DSL
class CliVariadicPositionLast {
    @CliSyntax(position = 1)
    String second

    @CliSyntax(position = 0)
    List<String> rest
}

@DSL
class CliRequiredVariadicPosition {
    @CliSyntax(position = 0)
    String first

    @Struct.Required
    @CliSyntax(position = 1)
    List<String> rest
}
