// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation

import com.blackbuild.klum.ast.*

/** One invocation owns the shared ToolScope and exactly one selected, keyed operation. */
@DSL
class Invocation {
    /** Shared diagnostic inputs for the selected operation. */
    @CliScope('Diagnostics') ToolScope tool

    /** Closed set of command alternatives. The CLI puts the selected alternative under the key {@code selected}. */
    @Field(alternatives = { [resolve: ResolveInvocation, render: RenderInvocation, schemas: SchemasInvocation, promote: PromoteInvocation] })
    Map<String, Operation> commands

    @Validate void exactlyOneCommand() {
        assert commands.size() == 1 : 'Select exactly one command'
    }
}

/** Explicit diagnostic inputs and effective trace policy shared by all commands. */
@DSL
class ToolScope {
    /** Default level for the Model and for diagnostic selection before construction. */
    public static final DiagnosticLevel DEFAULT_LEVEL = DiagnosticLevel.INFO

    /** Diagnostic detail on stderr. It applies independently of deployment selection. */
    @CliSyntax(hidden = true)
    DiagnosticLevel level = DEFAULT_LEVEL

    /** Explicit request for technical exception details. Defaults to false. */
    @CliSyntax(hidden = true)
    boolean stacktrace = false

    /** Whether to show technical details for this completed scope. */
    boolean showStacktraces() {
        showStacktraces(level, stacktrace)
    }

    /**
     * Computes the trace policy before or after Model construction.
     * @param level selected diagnostic level
     * @param requested explicit trace request
     * @return true for an explicit request or for DEBUG or TRACE
     */
    static boolean showStacktraces(DiagnosticLevel level, boolean requested) {
        requested || level == DiagnosticLevel.DEBUG || level == DiagnosticLevel.TRACE
    }
}

/** Console verbosity with stable lowercase structural input tokens. */
enum DiagnosticLevel {
    @Struct.Name('error') ERROR,
    @Struct.Name('info') INFO,
    @Struct.Name('debug') DEBUG,
    @Struct.Name('trace') TRACE
}

/** Base for a selected command. The key identifies its slot in the owning Invocation. */
@DSL
abstract class Operation {
    /** Key of this operation in the owner's commands map. */
    @Key String name

    /** Backlink to the Invocation that owns this operation and its shared diagnostics. */
    @Owner Invocation invocation
}

/** Base for commands that select an Operations checkout. */
@DSL
abstract class CheckoutOperation extends Operation {
    /** GitOps checkout containing schelm.yaml. Relative to the caller's working directory. */
    @CliSyntax(position = 0)
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String checkout
}

/** Resolve and verify Package products for a checkout. Optional credential references apply to admitted retrieval. */
@DSL
class ResolveInvocation extends CheckoutOperation {
    /** One HTTPS repository boundary; admits final expanded artifact URIs. */
    @CliSyntax(options = ['--repository-auth-scope'])
    String authScope
    /** Exact environment variable name; its value is read only for admitted retrieval. */
    @CliSyntax(options = ['--repository-username-env'])
    String usernameEnv
    /** Mounted username file, relative to the caller working directory. */
    @CliSyntax(options = ['--repository-username-file'])
    String usernameFile
    /** Exact environment variable name; tokens may be password values. */
    @CliSyntax(options = ['--repository-password-env'])
    String passwordEnv
    /** Mounted password file, relative to the caller working directory. */
    @CliSyntax(options = ['--repository-password-file'])
    String passwordFile
}

/** Export packaged authoring schemas to the checkout schemas directory. Uses local verified Packages after resolve. */
@DSL
class SchemasInvocation extends CheckoutOperation {}

/** Render the named Environment from verified local Packages to stdout or a complete output directory. */
@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class RenderInvocation extends CheckoutOperation {
    /** Explicit Environment name; no ambient deployment selection. */
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String environment

    /** Complete output directory; omission selects one YAML artifact on stdout. */
    @Validate({ it == null || !it.isBlank() })
    String output
}

/** Promote a finished local compiled Package without rebuilding executable components. */
@DSL
class PromoteInvocation extends Operation {
    /** Finished local compiled Package ZIP with CycloneDX 1.7 metadata. */
    @CliSyntax(position = 0)
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String source

    /** Target intrinsic Package version: X.Y.Z for source X.Y.Z-rc.N. */
    @CliSyntax(options = ['--to-version'])
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String targetVersion

    /** New local ZIP file; its parent must exist and the destination must not exist. */
    @CliSyntax(options = ['-o', '--output'])
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String output
}
