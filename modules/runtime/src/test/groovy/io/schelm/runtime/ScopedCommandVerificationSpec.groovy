// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import com.blackbuild.klum.ast.layer3.Cluster
import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.runtime.KlumConstruction
import com.blackbuild.klum.ast.runtime.KlumObjectSupport
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException
import spock.lang.Specification

class ScopedCommandVerificationSpec extends Specification {
    def 'a host verifies the selected command before allocating its handler'() {
        given:
        def rootFactory = {
            CommandConfiguration.Create.With {
                ready { endpoint 'selected' }
                dormant { }
            }
        }
        def scoped = KlumConstruction.withoutAutomaticVerification(rootFactory)
        def pending = scoped.commands.dormant
        def completed = scoped.commands.ready
        int allocated = 0
        def allocateHandler = { command ->
            KlumObjectSupport.of(command).validation.verify()
            allocated++
            command.endpoint
        }

        expect:
        scoped.commands.keySet() == ['ready', 'dormant'] as Set
        KlumObjectSupport.of(pending).validation.result.issues*.member == ['endpoint']
        allocateHandler(completed) == 'selected'
        allocated == 1

        when:
        allocateHandler(pending)

        then:
        thrown(KlumValidationException)
        allocated == 1

        when:
        rootFactory()

        then:
        thrown(KlumValidationException)
    }
}

@DSL
class CommandConfiguration {
    ReadyCommand ready
    DormantCommand dormant

    @Cluster(includeNulls = false)
    Map<String, ConfiguredCommand> getCommands() { [:] }
}

@DSL
abstract class ConfiguredCommand {
    @Required String endpoint
}

@DSL
class ReadyCommand extends ConfiguredCommand {}

@DSL
class DormantCommand extends ConfiguredCommand {}
