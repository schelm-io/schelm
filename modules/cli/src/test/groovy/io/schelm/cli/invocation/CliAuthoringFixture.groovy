// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation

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
    @CliOnly List<String> labels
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
