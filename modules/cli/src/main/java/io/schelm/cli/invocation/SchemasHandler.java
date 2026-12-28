// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import com.blackbuild.klum.cli.KlumCli;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;

/** Exports packaged authoring schemas to the selected checkout. */
public final class SchemasHandler implements InvocationCli.Handler {
    /** Exports while preserving checked publication failures at the host boundary. */
    @FunctionalInterface
    public interface Exporter {
        void export(File checkout, String deployment) throws IOException;
    }

    private final SchemasInvocation request;
    private final Exporter exporter;

    public SchemasHandler(SchemasInvocation request, Exporter exporter) {
        this.request = request;
        this.exporter = exporter;
    }

    @Override
    public void execute(InvocationCli.Context context) throws IOException {
        KlumCli.checkCancellation();
        exporter.export(new File(request.getCheckout()), request.getDeployment());
        if (context.level() != DiagnosticLevel.ERROR) {
            LoggerFactory.getLogger(SchemasHandler.class)
                    .info("Exported packaged authoring resources to checkout schemas directory");
        }
    }
}
