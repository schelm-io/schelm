// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.cli.invocation.*
import java.nio.charset.StandardCharsets

final class SchelmCli {

    static void main(String[] args) {
        launch(args, null)
    }

    @groovy.transform.PackageScope
    static void launch(String[] args, Closure<InvocationCli.Handler> factory) {
        PrintStream output = System.out
        int exitCode
        // The process host alone redirects evaluated Model/Package prints and owns exit.
        System.setOut(System.err)
        ProcessLogging logging
        try {
            logging = new ProcessLogging(System.err)
            def processFactory = { selected -> new ProcessHandler(factory == null ? handler(selected, System::getenv) : factory.call(selected)) }
            exitCode = run(args, output, System.err, System.getenv(), processFactory,
                    { level -> logging.select(level.toString().toUpperCase(Locale.ROOT)) },
                    { model -> ProcessLogging.validated() })
        } catch (Exception | LinkageError failure) {
            System.err.println('schelm: Cannot initialize executable logging; check the executable classpath')
            exitCode = ExitStatus.INTERNAL.code()
        } finally {
            logging?.close()
            System.setOut(output)
        }
        System.exit(exitCode)
    }

    static int run(String[] args, PrintStream out, PrintStream err,
                   Map<String, String> env = System.getenv(), Closure<InvocationCli.Handler> factory = null,
                   Closure levelSelected = {}, Closure constructed = {}) {
        def output = new PrintWriter(out, true, StandardCharsets.UTF_8)
        def diagnostic = new PrintWriter(err, true, StandardCharsets.UTF_8)
        boolean stacktrace = false
        Closure selection = { level, explicit ->
            stacktrace = explicit || DiagnosticDefaults.automaticStacktrace(DiagnosticLevel.valueOf(level.toString().toUpperCase(Locale.ROOT)))
            levelSelected.call(level)
        }
        Closure completion = { model -> stacktrace = model.tool.stacktrace; constructed.call(model) }
        try {
            def selectedFactory = factory ?: { selected -> handler(selected, env::get) }
            return new InvocationCli(selectedFactory, completion, selection, { failure -> if (stacktrace) CredentialTechnicalDiagnostic.print(failure, diagnostic) }).run(args, env, output, diagnostic)
        } catch (Exception | LinkageError | AssertionError failure) {
            return FailureDiagnostic.report(failure, diagnostic, stacktrace)
        } finally {
            output.flush()
            diagnostic.flush()
        }
    }

    private static final class ProcessHandler implements InvocationCli.Handler<Operation> {
        private final InvocationCli.Handler handler
        ProcessHandler(InvocationCli.Handler handler) { this.handler = handler }
        void execute(Operation request, InvocationCli.Context context) {
            ProcessLogging.starting()
            handler.execute(request, context)
            ProcessLogging.completed()
        }
    }

    private static InvocationCli.Handler handler(Operation selected, java.util.function.Function<String, String> environment) {
        if (selected instanceof PromoteInvocation) return new PromoteHandler(new PromotionService())
        if (selected instanceof ResolveInvocation) return new ResolveHandler({ checkout ->
            def authentication = io.schelm.distribution.RepositoryAuthentication.binding(selected.authScope,
                    selected.usernameEnv, selected.usernameFile, selected.passwordEnv, selected.passwordFile, environment)
            GitOpsRenderer.resolve(checkout, authentication)
        })
        if (selected instanceof SchemasInvocation) return new SchemasHandler(GitOpsRenderer::schemas)
        if (selected instanceof RenderInvocation) return new RenderHandler(GitOpsRenderer::render, new RenderOutputPolicy())
        throw new IllegalStateException('No explicitly bound handler')
    }
}
