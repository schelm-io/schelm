// SPDX-License-Identifier: Apache-2.0
package example

import io.schelm.projection.Canvas
import io.schelm.projection.Donor
import io.schelm.projection.From

import static example.Conventions.*

@Canvas
@InjectableLedger
class LedgerSummary {
    @Donor Service service
    @Donor @PrimaryRegion Region region
    @From({ service.name() + '@' + region.code() }) String label
    @From({ region }) Region effectiveRegion
}

@Canvas
class ExplicitLedger {
    @Donor Service service
    @Donor @PrimaryRegion Region region
}
