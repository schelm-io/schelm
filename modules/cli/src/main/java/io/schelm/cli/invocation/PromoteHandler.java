// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import io.schelm.cli.PromotionService;

/** Promotes a finished Package using the selected source, version and destination. */
public final class PromoteHandler implements InvocationCli.Handler {
    private final PromoteInvocation request;
    private final PromotionService service;

    public PromoteHandler(PromoteInvocation request, PromotionService service) {
        this.request = request;
        this.service = service;
    }

    @Override
    public void execute(InvocationCli.Context context) throws Exception {
        InvocationCli.checkCancellation();
        service.execute(request.getSource(), request.getTargetVersion(), request.getOutput(), context.out());
    }
}
