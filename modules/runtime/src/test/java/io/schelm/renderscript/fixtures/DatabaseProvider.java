// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderscript.fixtures;

import io.schelm.renderscript.Provides;

public interface DatabaseProvider {
    @Provides DatabaseDetails getDatabaseDetails();

    interface DatabaseDetails {
        String getEndpoint();
    }
}
