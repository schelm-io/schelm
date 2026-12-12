// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.renderscript.Provides
import io.schelm.renderscript.Requires
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.NeutralRenderValues

@Requires('standard-supplier/kafka-inputs') KafkaRenderInputs kafka
@Requires('standard-supplier/kafka-user') StrimziKafkaUser kafkaUser

// This Application owns entry selection and supplies its settings before completion.
@Provides('standard-supplier/neutral-config') NeutralRenderValues config =
    NeutralRenderValues.complete(metadata, environment, kafka.names, model.config)
