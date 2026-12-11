// SPDX-License-Identifier: Apache-2.0
import bindingfixture.supplier.RenderView
import io.schelm.projection.Project
import io.schelm.renderscript.DonorSource
import io.schelm.renderscript.Requires

@Project @DonorSource(donor = 'alternate', shared = Requires.DEFAULT_NAME) RenderView view
throw new AssertionError('declaration-control-body-executed')
