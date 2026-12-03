// SPDX-License-Identifier: Apache-2.0
import io.schelm.supplier.SupplierKafkaProjection
import io.schelm.renderer.ConfigMapProjection
import supplier.render.SupplierRender

Map kafka = SupplierKafkaProjection.resolve(metadata, environment, model)
SupplierRender.render(this, [kafkaEnabled: true, configMapName: ConfigMapProjection.runtimeName(metadata.id),
    configEntries: kafka.names, topics: kafka.topics, user: kafka.user])
