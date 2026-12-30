// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import com.blackbuild.klum.cli.KlumCli;
import io.schelm.cli.GitOpsTarget;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.function.Function;

/** Resolves the selected checkout using the host's repository binding. */
public final class ResolveHandler implements InvocationCli.Handler {
    private final ResolveInvocation request;
    private final Consumer<File> resolver;

    public ResolveHandler(ResolveInvocation request, Consumer<File> resolver) {
        this.request = request;
        this.resolver = resolver;
    }

    public static InvocationCli.Handler selectedTarget(ResolveInvocation request, Function<GitOpsTarget, Path> resolver) {
        return context -> {
            KlumCli.checkCancellation();
            report(context, resolver.apply(GitOpsTarget.from(request)));
        };
    }

    @Override
    public void execute(InvocationCli.Context context) {
        KlumCli.checkCancellation();
        String path = request.getTarget() == null ? request.getCheckout() : request.getTarget();
        resolver.accept(new File(path == null ? "." : path));
        report(context, null);
    }

    private static void report(InvocationCli.Context context, Path pin) {
        if (context.level() != DiagnosticLevel.ERROR)
            LoggerFactory.getLogger(ResolveHandler.class)
                    .info("Verified Package products{}; local sources checked, HTTP sources may use pinned cache",
                            pin == null ? "" : " and " + pin);
    }
}
