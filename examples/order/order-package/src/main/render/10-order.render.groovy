// SPDX-License-Identifier: Apache-2.0
import order.render.OrderViews
import supplier.render.SupplierRender

SupplierRender.render(this, OrderViews.from(metadata, environment, model))
