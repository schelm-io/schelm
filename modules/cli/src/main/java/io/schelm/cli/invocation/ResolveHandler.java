// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli.invocation;

import com.blackbuild.klum.cli.KlumCli;
import io.schelm.cli.GitOpsTarget;
import io.schelm.distribution.PackageResolver.Admission;
import io.schelm.distribution.PackageResolver.AdmittedPackage;
import io.schelm.distribution.PackageResolver.ReleaseAdmission;
import io.schelm.distribution.PackageResolver.Resolution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.function.Function;

/** Resolves the selected GitOps scope using the host's repository binding. */
public final class ResolveHandler implements InvocationCli.Handler {
    private final ResolveInvocation request;
    private final Function<GitOpsTarget, ? extends Resolution> resolver;

    public ResolveHandler(ResolveInvocation request, Function<GitOpsTarget, ? extends Resolution> resolver) {
        this.request = request;
        this.resolver = resolver;
    }

    @Override
    public void execute(InvocationCli.Context context) {
        KlumCli.checkCancellation();
        var result = resolver.apply(GitOpsTarget.from(request));
        if (context.level() == DiagnosticLevel.ERROR || result == null) return;
        var logger = LoggerFactory.getLogger(ResolveHandler.class);
        logger.info("Verified Package products for stage {} ({} locks); local sources checked, HTTP sources may use verified cache",
                result.stage(), result.lockPolicy().name().toLowerCase(Locale.ROOT));
        switch (result) {
            case Admission pair -> logPair(logger, pair);
            case ReleaseAdmission release -> {
                logger.info("Verified release {}:{} with {} members", display(release.release()), display(release.version()),
                        release.members().size());
                release.members().forEach((name, member) -> {
                    logger.info("Release member {} with Operations context {}/{}", display(name),
                            display(member.operationsContext()), display(member.operationsProfile()));
                    logPair(logger, member.pair());
                });
            }
        }
    }

    private static void logPair(Logger logger, Admission pair) {
        if (pair.application() != null) log(logger, pair.application());
        log(logger, pair.operations());
    }

    private static void log(Logger logger, AdmittedPackage proof) {
        var product = proof.product();
        var descriptor = product.descriptor();
        logger.info("Verified {} {}:{} SHA-256 {} ({})", descriptor.kind(), display(descriptor.id()), display(descriptor.version()),
                product.archiveSha256(), proof.lock() == null ? "local selection" : "lock " + display(proof.lock().toString()));
    }
    private static String display(String value) {
        return value.replaceAll("[\\p{Cntrl}\\p{Zl}\\p{Zp}]", "?");
    }

}
