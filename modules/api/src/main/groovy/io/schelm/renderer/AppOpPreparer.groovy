// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer;

import io.schelm.api.Application;
import io.schelm.api.Environment;
import io.schelm.api.FactBindings;
import io.schelm.api.PackageMetadata;

/** Package-owned binding and joint validation of the two completed Models. */
public interface AppOpPreparer<A extends Application, E extends Environment> {
    Object prepare(PackageMetadata metadata, A application, E environment, FactBindings bindings);
}
