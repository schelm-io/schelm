// SPDX-License-Identifier: Apache-2.0
package example.echo

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Owner
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.blackbuild.klum.ast.Validate
import com.blackbuild.klum.cli.CliCommand
import com.blackbuild.klum.cli.CliOnly
import com.blackbuild.klum.cli.CliScope
import com.blackbuild.klum.cli.CliSyntax

@DSL
class EchoInvocation {
    String workspace = '.'

    @CliSyntax(options = '--dry-run')
    boolean dryRun

    String label = 'default'

    @Required @CliScope('Shared defaults')
    EchoDefaults defaults

    @CliCommand EchoRequest echo
    @CliCommand(aliases = 'st') StatusRequest status

    /** Inspect a target interactively. */
    @CliCommand(aliases = 'verify') InspectRequest inspect

    /** Audit a target for compliance. */
    @CliCommand @Struct.Name('audit') InspectRequest auditRequest
}

@DSL
class EchoDefaults {
    @Validate({ it != null && !it.isBlank() })
    String zone = 'local'
}

@DSL
abstract class EchoOperation {
    @Owner EchoInvocation invocation
}

/** Show the effective workspace and return status 7. */
@DSL
class StatusRequest extends EchoOperation {}

/** Examine a target. */
@DSL
class InspectRequest extends EchoOperation {
    /** Select the target to inspect. */
    @Struct.Name('target-name')
    @Validate({ it != null && !it.isBlank() })
    String target
}

/** Print messages in order. */
@DSL
class EchoRequest extends EchoOperation {
    /** Messages to print. */
    @CliSyntax(position = 0)
    List<String> messages

    /** Append one suffix. */
    @CliSyntax(options = ['-s', '--suffix'])
    List<String> suffixes

    /** Convert the messages to uppercase. */
    @CliSyntax(options = ['-a', '--uppercase'])
    boolean uppercase

    @CliOnly @CliSyntax(options = '--echo-label') String label

    @Validate
    void validMessages() {
        assert !messages.empty && messages.every { !it.isBlank() }: 'Supply at least one message, with no blank messages'
    }
}
