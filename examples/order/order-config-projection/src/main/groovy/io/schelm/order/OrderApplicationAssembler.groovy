// SPDX-License-Identifier: Apache-2.0
package io.schelm.order

import io.schelm.api.Environment
import io.schelm.api.ModelFileLoader
import io.schelm.environment.OrderEnvironment
import io.schelm.ops.OpsEnvironment
import com.blackbuild.klum.ast.DelegatesToBuilder

/**
 * Application-owned assembly boundary for the Order application.
 *
 * <p>ScHelm supplies one selected base Environment and the deployment-specific
 * input. This assembler owns the temporary adaptation to {@link OrderEnvironment}
 * and materializes the application exactly once. Neither ScHelm nor Operations
 * needs to construct or otherwise know the application-specific Environment
 * subtype. General ordered composition is tracked by
 * <a href="https://github.com/klum-dsl/klum-ast/issues/304">KlumAST #304</a>.</p>
 */
final class OrderApplicationAssembler {
    private OrderApplicationAssembler() {}

    /** Applies the application recipe to an already completed Operations Environment. */
    static OrderApplication materialize(
        OrderEnvironment selectedEnvironment,
        File recipe,
        @DelegatesToBuilder(OrderApplication) Closure<?> applicationInput = {}
    ) {
        ModelFileLoader.load(OrderApplication, recipe,
            [environment: selectedEnvironment], applicationInput)
    }

    /**
     * Materializes the Order application for one selected Environment.
     *
     * <p>The file loader interprets input and binds the completed Environment
     * before the application's ordinary lifecycle tail.</p>
     *
     * @param selectedEnvironment base Environment selected by ScHelm
     * @param auditDatabaseHost Operations-owned deployment input
     * @param auditDatabasePort Operations-owned deployment input
     * @param recipe selected Application script file
     * @param applicationInput optional typed deployment overrides applied in the same lifecycle
     * @return one completed and validated Environment-bound application
     */
    static OrderApplication materialize(
        Environment selectedEnvironment,
        String auditDatabaseHost,
        Integer auditDatabasePort,
        File recipe,
        @DelegatesToBuilder(OrderApplication) Closure<?> applicationInput = {}
    ) {
        OrderEnvironment orderEnvironment = compose(
            selectedEnvironment,
            auditDatabaseHost,
            auditDatabasePort
        )

        materialize(orderEnvironment, recipe, applicationInput)
    }

    /**
     * Adapts the selected Operations Environment without mutating its source.
     */
    private static OrderEnvironment compose(
        Environment selectedEnvironment,
        String auditDatabaseHost,
        Integer auditDatabasePort
    ) {
        if (!(selectedEnvironment instanceof OpsEnvironment)) {
            String actualType = selectedEnvironment?.class?.name ?: 'null'
            throw new IllegalArgumentException(
                "Order requires an OpsEnvironment but received $actualType"
            )
        }

        OrderEnvironment.Create.With(
            copyFrom: selectedEnvironment,
            selectedEnvironment.name
        ) {
            if (auditDatabaseHost != null || auditDatabasePort != null) {
                auditDatabase {
                    host auditDatabaseHost
                    port auditDatabasePort
                }
            }
        }
    }
}
