// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.Application
import io.schelm.api.Environment
import io.schelm.api.FactBindings
import io.schelm.api.PackageMetadata
import io.schelm.api.PlatformFacts
import io.schelm.renderer.AppOpPreparer
import io.schelm.renderscript.Provides

/** Binds the neutral configuration and Kafka inputs before rendering. */
final class NeutralAppOpPreparer implements AppOpPreparer<Application, Environment> {
    @Override
    Object prepare(PackageMetadata metadata, Application application, Environment environment, FactBindings bindings) {
        def kafka = SupplierKafkaProjection.prepareServices(metadata, environment, application, bindings)
        PlatformFacts platform = bindings.require('platform', 'platform', null, PlatformFacts, 'platform')
        new NeutralPreparedInputs(kafka.messaging, platform)
    }

    private static final class NeutralPreparedInputs implements KafkaServicesData {
        final KafkaRenderInputs messaging
        private final PlatformFacts platform

        NeutralPreparedInputs(KafkaRenderInputs messaging, PlatformFacts platform) {
            this.messaging = messaging
            this.platform = platform
        }

        @Provides
        PlatformFacts platform() { platform }
    }
}
