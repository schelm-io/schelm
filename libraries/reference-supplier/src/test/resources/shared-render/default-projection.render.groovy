// SPDX-License-Identifier: Apache-2.0
import io.schelm.renderscript.Provides
import io.schelm.renderscript.Requires

@Requires('neutral/default-image-input') String input
@Provides('neutral/workload-image') String image = probe.resolveDefault(input)
