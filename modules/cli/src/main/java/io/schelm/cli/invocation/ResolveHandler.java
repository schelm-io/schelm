// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import com.blackbuild.klum.cli.KlumCli;
import io.schelm.cli.GitOpsTarget;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.function.Function;

/** Resolves the selected GitOps scope using the host's repository binding. */
public final class ResolveHandler implements InvocationCli.Handler {
    private final ResolveInvocation request;
    private final Function<GitOpsTarget, Path> resolver;

    public ResolveHandler(ResolveInvocation request, Function<GitOpsTarget, Path> resolver) {
        this.request = request;
        this.resolver = resolver;
    }

    @Override
    public void execute(InvocationCli.Context context) {
        KlumCli.checkCancellation();
        Path pin = resolver.apply(GitOpsTarget.from(request));
        if (context.level() != DiagnosticLevel.ERROR)
            LoggerFactory.getLogger(ResolveHandler.class)
                    .info("Verified Package products{}; local sources checked, HTTP sources may use pinned cache",
                            pin == null ? "" : " and " + pin);
    }
}
