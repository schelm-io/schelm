// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import com.blackbuild.klum.cli.logging.ProcessLogging;
import io.schelm.cli.invocation.DiagnosticLevel;
import io.schelm.cli.invocation.Invocation;
import io.schelm.cli.invocation.InvocationCli;
import io.schelm.cli.invocation.Operation;
import io.schelm.cli.invocation.OpsInvocation;
import io.schelm.cli.invocation.PromoteHandler;
import io.schelm.cli.invocation.PromoteInvocation;
import io.schelm.cli.invocation.RenderHandler;
import io.schelm.cli.invocation.RenderInvocation;
import io.schelm.cli.invocation.ResolveHandler;
import io.schelm.cli.invocation.ResolveInvocation;
import io.schelm.cli.invocation.SchemasHandler;
import io.schelm.cli.invocation.SchemasInvocation;
import io.schelm.cli.invocation.ToolScope;
import io.schelm.distribution.RepositoryAuthentication;
import org.slf4j.LoggerFactory;

import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/** ScHelm executable entry point and explicit bindings for the validated invocation. */
public final class SchelmCli {
    private SchelmCli() {}

    public static void main(String[] args) {
        launch(args, null);
    }

    static void launch(String[] args, Function<Operation, InvocationCli.Handler> factory) {
        PrintStream output = System.out;
        int exitCode;
        // Only the process host redirects incidental Model/Package prints and owns exit.
        System.setOut(System.err);
        try (var logging = new ProcessLogging(System.err)) {
            var logger = LoggerFactory.getLogger(ProcessLogging.class);
            var logContext = (LoggerContext) LoggerFactory.getILoggerFactory();
            var validator = logContext.getLogger("org.hibernate.validator");
            var provider = logContext.getLogger("org.jboss.logging");
            var env = System.getenv();
            exitCode = run(args, output, System.err, env, selected -> {
                var handler = factory == null ? handler(selected, env::get) : factory.apply(selected);
                if (handler == null) return null;
                return (InvocationCli.StatusHandler) context -> {
                    logger.debug("Starting selected operation");
                    var status = handler.executeWithStatus(context);
                    logger.debug("Selected operation completed");
                    return status;
                };
            }, level -> {
                logging.select(level.name());
                // Keep framework warnings and errors without enabling bootstrap or internal diagnostics.
                Level frameworkLevel = level == DiagnosticLevel.ERROR ? Level.ERROR : Level.WARN;
                validator.setLevel(frameworkLevel);
                provider.setLevel(frameworkLevel);
            }, model -> logger.trace("Invocation model validated"));
        } catch (Exception | LinkageError failure) {
            System.err.println("schelm: Cannot initialize executable logging; check the executable classpath");
            exitCode = ExitStatus.INTERNAL.code();
        } finally {
            System.setOut(output);
        }
        System.exit(exitCode);
    }

    /**
     * Runs one invocation using caller-owned streams and environment. The
     * embedding host retains control of process logging and JVM state.
     */
    public static int run(String[] args, PrintStream out, PrintStream err, Map<String, String> env) {
        return run(args, out, err, env, null);
    }

    public static int run(String[] args, PrintStream out, PrintStream err, Map<String, String> env,
                   Function<Operation, InvocationCli.Handler> factory) {
        return run(args, out, err, env, factory, level -> {}, model -> {});
    }

    private static int run(String[] args, PrintStream out, PrintStream err, Map<String, String> env,
                           Function<Operation, InvocationCli.Handler> factory,
                           Consumer<DiagnosticLevel> levelSelected, Consumer<Invocation> constructed) {
        var output = new PrintWriter(out, true, StandardCharsets.UTF_8);
        var diagnostic = new PrintWriter(err, true, StandardCharsets.UTF_8);
        // Parse and validation failures can occur before there is a ToolScope.
        class Diagnostics {
            boolean stacktrace;

            void select(DiagnosticLevel level, boolean requested) {
                stacktrace = ToolScope.showStacktraces(level, requested);
                levelSelected.accept(level);
            }

            void complete(Invocation model) {
                stacktrace = model.getTool().showStacktraces();
                constructed.accept(model);
            }

            void print(Exception failure) {
                if (stacktrace) CredentialTechnicalDiagnostic.print(failure, diagnostic);
            }
        }
        var state = new Diagnostics();
        try {
            Function<Operation, InvocationCli.Handler> selectedFactory =
                    factory == null ? selected -> handler(selected, env::get) : factory;
            return new InvocationCli(selectedFactory, state::complete, state::select, state::print)
                    .run(args, env, output, diagnostic);
        } catch (Exception | LinkageError | AssertionError failure) {
            return FailureDiagnostic.report(failure, diagnostic, state.stacktrace);
        } finally {
            output.flush();
            diagnostic.flush();
        }
    }

    private static InvocationCli.Handler handler(Operation selected, Function<String, String> environment) {
        return switch (selected) {
            case PromoteInvocation request -> new PromoteHandler(request, new PromotionService());
            case ResolveInvocation request -> new ResolveHandler(request, target -> {
                var authentication = RepositoryAuthentication.binding(request.getAuthScope(),
                        request.getUsernameEnv(), request.getUsernameFile(),
                        request.getPasswordEnv(), request.getPasswordFile(), environment);
                return GitOpsRenderer.resolve(target, authentication, request.isWriteLock());
            });
            case OpsInvocation request -> (InvocationCli.StatusHandler) context ->
                    GitOpsRenderer.operationsWithStatus(request, context.out());
            case SchemasInvocation request -> new SchemasHandler(request, GitOpsRenderer::schemas);
            case RenderInvocation request -> new RenderHandler(request, GitOpsRenderer::renderTo, new RenderOutputPolicy());
            default -> throw new IllegalStateException("No explicitly bound handler");
        };
    }
}
