// SPDX-License-Identifier: Apache-2.0
import io.schelm.binding.Provides
import io.schelm.binding.Requires

@Requires('neutral/default-image-input') String input
@Provides('neutral/workload-image') String image = probe.resolveDefault(input)
