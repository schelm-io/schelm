// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation

import com.blackbuild.klum.ast.*
import com.blackbuild.klum.ast.layer3.Cluster
import com.blackbuild.klum.cli.CliPolicy
import com.blackbuild.klum.cli.CliScope
import com.blackbuild.klum.cli.CliSetting
import com.blackbuild.klum.cli.CliSyntax

/** Configured command tree with shared diagnostic inputs. */
@DSL
class Invocation {
    /** Shared diagnostic inputs for every command. */
    @Required @CliScope('Diagnostics') ToolScope tool

    ResolveInvocation resolve
    RenderInvocation render
    SchemasInvocation schemas
    PromoteInvocation promote
    OpsInvocation ops

    @Cluster(includeNulls = false)
    Map<String, Operation> getCommands() { [:] }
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

/** Base for commands that select an Operations checkout. */
@DSL
abstract class CheckoutOperation extends Operation {
    /** GitOps checkout containing schelm.yaml. Relative to the caller's working directory. */
    @CliSyntax(position = 0)
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String checkout

    /** Select deployments/<name>/schelm.yaml, with its own schelm.lock. */
    @CliSyntax(options = ['--deployment'])
    @Validate({ it == null || it ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ })
    String deployment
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

/** Validate or author Operations from a reviewed deployment selection. */
@DSL
class OpsInvocation extends Operation {
    /** Select validate, init, template, schemas or ide. */
    @CliSyntax(position = 0)
    @Struct.Required @Required
    OpsAction action

    /** GitOps checkout containing the selected deployment. */
    @CliSyntax(position = 1)
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String checkout

    /** Select deployments/<name>/schelm.yaml, with its own schelm.lock. */
    @Validate({ it == null || it ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ })
    String deployment

    /** Stage required by validate and template. */
    @CliSyntax(options = ['-e', '--environment'])
    @Validate({ it == null || it ==~ /[A-Za-z0-9][A-Za-z0-9_-]{0,127}/ })
    String environment

    /** Checkout-relative YAML file selected by the stage plan. Template defaults to the Environment file. */
    @Validate({ it == null || !it.isBlank() })
    String file

    /** Reviewable association output for vscode or intellij. Required by ide. */
    OpsEditor editor

    @Validate
    void optionsForAction() {
        assert (environment != null) == (action in [OpsAction.VALIDATE, OpsAction.TEMPLATE]):
            'Select --environment for validate or template'
        assert file == null || action == OpsAction.TEMPLATE: 'Use --file with template'
        assert (editor != null) == (action == OpsAction.IDE): 'Select --editor for ide'
    }
}

enum OpsAction {
    @Struct.Name('validate') VALIDATE,
    @Struct.Name('init') INIT,
    @Struct.Name('template') TEMPLATE,
    @Struct.Name('schemas') SCHEMAS,
    @Struct.Name('ide') IDE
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
