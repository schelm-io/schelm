// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Provides
import io.schelm.renderscript.Requires
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.KafkaTopics
import io.schelm.supplier.SupplierKafkaProjection

@Requires('standard-supplier/kafka-inputs') KafkaRenderInputs kafka
@Provides('standard-supplier/kafka-topics') KafkaTopics topics = SupplierKafkaProjection.topics(kafka)
