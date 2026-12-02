// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation

import com.blackbuild.klum.ast.*
import java.lang.annotation.*

// CLI syntax is deliberately separate from Klum's semantic relationship/default/validation metadata.
@Retention(RetentionPolicy.RUNTIME)
@Target([ElementType.FIELD])
@interface CliSyntax {
    String[] options() default []
    int position() default -1
}

@Retention(RetentionPolicy.RUNTIME)
@Target([ElementType.FIELD])
@interface CliScope {}

@DSL
class Invocation {
    @CliScope ToolScope tool

    // The semantic schema, rather than a second annotated parser tree, owns the closed selection.
    @Field(alternatives = { [resolve: ResolveInvocation, render: RenderInvocation, schemas: SchemasInvocation, promote: PromoteInvocation] })
    Map<String, Operation> commands

    @Validate void exactlyOneCommand() {
        assert commands.size() == 1 : 'Select exactly one command'
    }
}

@DSL
class ToolScope {
    /** Diagnostic detail on stderr; never changes the selected deployment. */
    @Default(code = { DiagnosticDefaults.level() })
    DiagnosticLevel level

    /** Include JVM technical exception details; automatic at DEBUG/TRACE; credential-owned errors omit messages. */
    @Default(code = { DiagnosticDefaults.automaticStacktrace(level) })
    Boolean stacktrace

    @Validate void stacktracePolicy() {
        assert stacktrace || !DiagnosticDefaults.automaticStacktrace(level) : 'DEBUG/TRACE requires technical stack traces'
    }
}

/** Shared context-free authority, usable before Model construction without running its lifecycle. */
final class DiagnosticDefaults {
    static DiagnosticLevel level() { DiagnosticLevel.INFO }
    static boolean automaticStacktrace(DiagnosticLevel level) {
        level in [DiagnosticLevel.DEBUG, DiagnosticLevel.TRACE]
    }
}

enum DiagnosticLevel {
    @Struct.Name('error') ERROR,
    @Struct.Name('info') INFO,
    @Struct.Name('debug') DEBUG,
    @Struct.Name('trace') TRACE
}

@DSL
abstract class Operation {
    @Key String name
    @Owner Invocation invocation

}

@DSL
abstract class CheckoutOperation extends Operation {
    /** GitOps checkout containing schelm.yaml. Relative to the caller's working directory. */
    @CliSyntax(position = 0)
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String checkout
}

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

@DSL
class RenderInvocation extends CheckoutOperation {
    /** Explicit Environment name; no ambient deployment selection. */
    @CliSyntax(options = ['-e', '--environment'])
    @Struct.Required
    @Validate({ it != null && !it.isBlank() })
    String environment

    /** Complete output directory; omission selects one YAML artifact on stdout. */
    @CliSyntax(options = ['-o', '--output'])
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
