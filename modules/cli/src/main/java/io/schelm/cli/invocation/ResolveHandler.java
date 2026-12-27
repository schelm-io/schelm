// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import com.blackbuild.klum.cli.KlumCli;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.function.Consumer;

/** Resolves the selected checkout using the host's repository binding. */
public final class ResolveHandler implements InvocationCli.Handler {
    private final ResolveInvocation request;
    private final Consumer<File> resolver;

    public ResolveHandler(ResolveInvocation request, Consumer<File> resolver) {
        this.request = request;
        this.resolver = resolver;
    }

    @Override
    public void execute(InvocationCli.Context context) {
        KlumCli.checkCancellation();
        resolver.accept(new File(request.getCheckout()));
        if (context.level() != DiagnosticLevel.ERROR) {
            LoggerFactory.getLogger(ResolveHandler.class)
                    .info("Verified Package products and schelm.lock; local sources checked, HTTP sources may use pinned cache");
        }
    }
}
