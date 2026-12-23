// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.CompileStatic

import static example.Conventions.*

@CompileStatic
class GroovyCaller {
    static void main(String[] args) {
        Service service = new Service('ledger')
        Region region = new Region('eu')
        LedgerSummary summary = new LedgerSummary(service, region)
        assert summary.service.is(service)
        assert summary.region.is(region)
        assert summary.label == 'ledger@eu'
        assert summary.effectiveRegion.is(region)
        println 'Statically compiled Groovy caller preserved both donor references and derived ledger@eu'
    }
}
