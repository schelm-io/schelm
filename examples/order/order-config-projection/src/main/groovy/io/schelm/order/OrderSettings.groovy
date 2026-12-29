// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.api.PostgresFacts
import io.schelm.binding.FromModel
import io.schelm.binding.Requires

/** Order configuration and the independently selected storage inputs. */
final class OrderSettings {
    final OrderApplication application
    final PostgresFacts database
    final PostgresFacts auditDatabase

    /**
     * @param application Original completed Order Model.
     * @param database PostgreSQL endpoint for Order runtime data.
     * @param auditDatabase PostgreSQL endpoint required for the audit workload.
     */
    OrderSettings(@FromModel OrderApplication application, @Requires('database') PostgresFacts database,
                  @Requires('auditDatabase') PostgresFacts auditDatabase) {
        this.application = application
        this.database = database
        this.auditDatabase = auditDatabase
    }

    String getVersion() { application.version }
    OrderConfig getConfig() { application.config }
}
