// SPDX-License-Identifier: Apache-2.0
package example.app

import com.blackbuild.klum.ast.DSL
import io.schelm.api.Application
import example.supplier.Settings

/** Concrete Application contract. Workload image versions remain caller inputs. */
@DSL class ServiceApplication extends Application {
    Settings settings
    String label = 'example'
}
