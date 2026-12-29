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
class CliAuthoringSettings {
    String tag
    List<String> features = ['schema']

    @CliScope('Shared inputs')
    CliAuthoringBundle bundle
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliAuthoringRoot extends CliAuthoringSettings {
    @CliCommand CliAuthoringFixture notes
    @CliCommand CliInheritedFixture inherited
    @CliCommand CliInheritedFixture sibling
    @CliCommand CliExplicitOnlyFixture explicit
    @CliCommand @Struct.Name('long-only') CliLongOnlyFixture longOnly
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

@DSL
class CliCollidingVersion {
    String version
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliUnsupportedSourceRoot extends CliAuthoringSettings {
    @CliCommand CliUnsupportedSource notes
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliBundleSourceRoot extends CliAuthoringSettings {
    @CliCommand CliBundleSource notes
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliUnsupportedProfileRoot extends CliAuthoringSettings {
    @CliCommand CliUnsupportedStructProfile notes
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliUnsupportedOptionRoot extends CliAuthoringSettings {
    @CliCommand CliUnsupportedOptionFixture notes
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliUnsupportedPositionalRoot extends CliAuthoringSettings {
    @CliCommand CliUnsupportedPositionalFixture notes
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliUnsupportedOptOutRoot extends CliAuthoringSettings {
    @CliCommand CliUnsupportedOptOutFixture notes
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliRequiredVariadicRoot extends CliAuthoringSettings {
    @CliCommand CliRequiredVariadicPosition notes
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliVariadicFirstRoot extends CliAuthoringSettings {
    @CliCommand CliVariadicPositionFirst notes
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliVariadicLastRoot extends CliAuthoringSettings {
    @CliCommand CliVariadicPositionLast notes
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliCollidingAliasesRoot extends CliAuthoringSettings {
    @CliCommand CliCollidingAliases conflict
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliCollidingBundleRoot extends CliAuthoringSettings {
    @CliCommand CliCollidingBundle conflict
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliCollidingHelpRoot extends CliAuthoringSettings {
    @CliCommand CliCollidingHelp conflict
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliCollidingVersionRoot extends CliAuthoringSettings {
    @CliCommand CliCollidingVersion conflict
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliCollidingDiagnosticsRoot extends CliAuthoringSettings {
    @CliCommand CliCollidingDiagnostics conflict
}

@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class CliCollidingPropertiesRoot extends CliAuthoringSettings {
    @CliCommand CliCollidingProperties conflict
}
