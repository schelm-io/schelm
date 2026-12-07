// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderexec.RunKey
import io.schelm.supplier.SupplierKafkaProjection
import supplier.render.SupplierRender

@Override
Set<RunKey<?>> requires() { [SupplierKafkaProjection.USER] as Set }

SupplierRender.renderUser(this, this.shared.require(SupplierKafkaProjection.USER))
