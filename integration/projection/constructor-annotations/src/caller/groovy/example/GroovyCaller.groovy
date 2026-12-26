// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.CompileStatic
import io.schelm.projection.CanvasConstructor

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
        if (args) {
            def constructor = LedgerSummary.getConstructor(Service, Region)
            assert constructor.isAnnotationPresent(CanvasConstructor)
            assert constructor.parameters.every { it.namePresent }
            String signature = constructor.parameters.collect {
                "'${it.name}': '${it.type.canonicalName}'"
            }.join(', ')
            def gdsl = new File(args[0]).getText('UTF-8')
            assert gdsl.readLines().findAll { it.startsWith('contribute(') } == [
                    "contribute(ctype: PsiJavaPatterns.psiClass().withQualifiedName('example.LedgerSummary')) {"
            ]
            assert gdsl.contains("constructor name: 'LedgerSummary', containingClass: 'example.LedgerSummary', params: [${signature}]".toString())
            println "Canvas descriptor agrees with the finished JAR's constructor: ${signature}"
        }
        println 'Statically compiled Groovy caller preserved both donor references and derived ledger@eu'
    }
}
