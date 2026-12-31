// SPDX-License-Identifier: Apache-2.0
package inspection.contract

import java.util.logging.Level
import java.util.logging.Logger

interface Endpoint {
    String getHost()
}

class Observation {
    static void record(String event, Object original) {
        Logger.getLogger('schelm.inspection.fixture').log(Level.INFO, event, original)
    }
}
