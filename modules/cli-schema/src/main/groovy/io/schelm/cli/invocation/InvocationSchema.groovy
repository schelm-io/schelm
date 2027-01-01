// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation

import com.blackbuild.klum.ast.*
import com.blackbuild.klum.cli.CliCommand
import com.blackbuild.klum.cli.CliPolicy
import com.blackbuild.klum.cli.CliScope
import com.blackbuild.klum.cli.CliSetting
import com.blackbuild.klum.cli.CliSyntax

/** Configured command tree with shared diagnostic inputs. */
@DSL
class Invocation {
    /** Shared diagnostic inputs for every command. */
    @Required @CliScope('Diagnostics') ToolScope tool

    @CliCommand ResolveInvocation resolve
    @CliCommand RenderInvocation render
    @CliCommand SchemasInvocation schemas
    @CliCommand PromoteInvocation promote
    @CliCommand OpsInvocation ops
}

/** Explicit diagnostic inputs and effective trace policy shared by all commands. */
@DSL
class ToolScope {
    /** Default level for the Model and for diagnostic selection before construction. */
    public static final DiagnosticLevel DEFAULT_LEVEL = DiagnosticLevel.INFO

    /** Diagnostic detail on stderr. It applies independently of deployment selection. */
    @CliSyntax(hidden = true)
    @Required DiagnosticLevel level = DEFAULT_LEVEL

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

/** Base for the typed command requests. */
@DSL
abstract class Operation {
    /** Backlink to the Invocation that owns this operation and its shared diagnostics. */
    @Owner Invocation invocation
}

/** Common checkout, target and stage inputs for GitOps commands. */
@DSL
abstract class CheckoutOperation extends Operation {
    /** Explicit GitOps root. Relative to the caller's working directory. */
    @CliSyntax(options = ['--checkout'])
    @Validate({ it == null || !it.isBlank() })
    String checkout

    /** Select a deployment registered in schelm-repo.yaml. */
    @CliSyntax(options = ['--deployment'])
    @Validate({ it == null || it ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ })
    String deployment

    /** Select a registered Operations context for resolve or intrinsic ops commands. */
    @CliSyntax(options = ['--operations'])
    @Validate({ it == null || it ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ })
    String operations

    /** Select a release group registered in schelm-repo.yaml for resolve or render. */
    @CliSyntax(options = ['--release'])
    @Validate({ it == null || it ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ })
    String release

    /** Select a stage, or assert agreement with the repository's activeStage. */
    @CliSyntax(options = ['-s', '--stage'])
    @Validate({ it == null || it ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ })
    String stage

    abstract String getTarget()

    @Validate
    void oneTarget() {
        assert [getTarget(), deployment, operations, release].count { it != null } <= 1:
            'Select one positional target, --deployment, --operations or --release'
    }
}

@DSL
abstract class TargetOperation extends CheckoutOperation {
    /** Registered file or directory, relative to the caller's working directory. */
    @CliSyntax(position = 0)
    @Validate({ it == null || !it.isBlank() })
    String target
}

/** Resolve and verify Package products for a checkout. Use --release to verify a complete release group. */
@DSL
class ResolveInvocation extends TargetOperation {
    /** Write the Application pin for a release group or deployment, or the Operations Package pin for a context. */
    @CliSyntax(options = ['--write-lock'])
    boolean writeLock = false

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

/** Export authoring schemas. Run resolve --release first for a release group member, then choose that member with --deployment. */
@DSL
class SchemasInvocation extends TargetOperation {}

/** Render from verified local Packages. Select --release for checked directory publication. */
@DSL
@CliPolicy(shortAliases = CliSetting.ENABLED)
class RenderInvocation extends TargetOperation {
    /** Release output is fixed at published/releases/RELEASE/STAGE. For a deployment, override render.output or use '-' for stdout. */
    String output

    @Validate
    void independentOutput() {
        assert release != null || output == null || !output.isBlank(): 'An explicit output path must not be blank'
    }
}

/** Inspect declared bindings, validate inventory or author Operations for the selected target. */
@DSL
class OpsInvocation extends CheckoutOperation {
    /** Select inspect, validate, template, schemas or ide. Inspect requires an Application deployment. */
    @CliSyntax(position = 0)
    @Struct.Required @Required
    OpsAction action

    /** Registered file or directory, relative to the caller's working directory. */
    @CliSyntax(position = 1)
    @Validate({ it == null || !it.isBlank() })
    String target

    /** Checkout-relative YAML file selected by the stage plan. Template defaults to the Environment file. */
    @Validate({ it == null || !it.isBlank() })
    String file

    /** Reviewable association output for vscode or intellij. Required by ide. */
    OpsEditor editor

    /** Inspection report format: text (default) or versioned JSON. */
    OpsFormat format

    @Validate
    void optionsForAction() {
        assert file == null || action == OpsAction.TEMPLATE: 'Use --file with template'
        assert (editor != null) == (action == OpsAction.IDE): 'Select --editor for ide'
        assert format == null || action == OpsAction.INSPECT: 'Use --format with inspect'
    }
}

enum OpsAction {
    @Struct.Name('inspect') INSPECT,
    @Struct.Name('validate') VALIDATE,
    @Struct.Name('template') TEMPLATE,
    @Struct.Name('schemas') SCHEMAS,
    @Struct.Name('ide') IDE
}

enum OpsFormat {
    @Struct.Name('text') TEXT,
    @Struct.Name('json') JSON
}

enum OpsEditor {
    @Struct.Name('vscode') VSCODE,
    @Struct.Name('intellij') INTELLIJ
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
