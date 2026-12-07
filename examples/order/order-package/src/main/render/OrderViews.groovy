// SPDX-License-Identifier: Apache-2.0
package order.render

import io.schelm.api.PackageMetadata
import io.schelm.order.OrderApplication
import io.schelm.consumer.OrderConfigEntriesProjection
import io.schelm.renderer.ConfigMapProjection

/** Resolved business inputs for target authoring; no Kubernetes document Maps or source reconstruction. */
class OrderViews {
    String configMapName
    Map<String, String> configEntries

    static OrderViews from(PackageMetadata metadata, Map<String, String> names, OrderApplication application) {
        new OrderViews(configMapName: ConfigMapProjection.runtimeName(metadata.id),
            configEntries: OrderConfigEntriesProjection.from(application, names))
    }
}
