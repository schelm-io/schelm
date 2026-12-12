// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Provides
import io.schelm.supplier.KafkaRenderInputs
import io.schelm.supplier.SupplierKafkaProjection

@Provides('standard-supplier/kafka-inputs') KafkaRenderInputs kafka = SupplierKafkaProjection.resolve(metadata, environment, model)
