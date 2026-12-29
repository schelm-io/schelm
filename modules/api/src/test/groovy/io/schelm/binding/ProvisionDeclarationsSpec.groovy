// SPDX-License-Identifier: Apache-2.0
package io.schelm.binding

import io.schelm.renderexec.PreparedProvisionFailure
import spock.lang.Specification

import static io.schelm.renderexec.PreparedProvisionFailure.Reason.*

class ProvisionDeclarationsSpec extends Specification {
    def 'a provision uses its declared owner selector and snapshots aliases once across getter slots'() {
        given:
        def owner = new Owner()
        def reads = new ProvisionDeclarations.Reads()

        when:
        def declarations = ProvisionDeclarations.getters(Owner).collectEntries { [(it.getter().name): it] }
        def first = declarations.first.keys(owner, reads)
        def second = declarations.second.keys(owner, reads)
        owner.aliases.clear()
        def values = declarations.values().collect { it.read(owner, reads) }

        then:
        first*.name() == ['first', 'group/second']
        second*.name() == ['first', 'group/second']
        first*.type().unique() == [String]
        second*.type().unique() == [CharSequence]
        values[0].is(owner.label) && values[1].is(owner.label)
        owner.selectorReads == 1
        owner.provisionReads == 2
    }

    def 'invalid selector metadata is rejected from the declared ABI'() {
        when:
        ProvisionDeclarations.getters(view)

        then:
        def failure = thrown(PreparedProvisionFailure)
        failure.reason() == reason

        where:
        view             | reason
        MissingOnOwner   | INVALID_SELECTOR
        StaticSelector   | INVALID_SELECTOR
        PathSelector     | INVALID_SELECTOR
        BothSources      | CONFLICTING_KEY_SOURCES
        RawSelector      | INVALID_SELECTOR_TYPE
        WildcardSelector | INVALID_SELECTOR_TYPE
        ArraySelector    | INVALID_SELECTOR_TYPE
    }

    def 'snapshot rejects invalid selector values without echoing their contents'() {
        given:
        def owner = new Owner(aliases: aliases)
        def declaration = ProvisionDeclarations.getters(Owner).first()

        when:
        declaration.keys(owner, new ProvisionDeclarations.Reads())

        then:
        def failure = thrown(PreparedProvisionFailure)
        failure.reason() == reason
        !failure.message.contains('sensitive value')
        owner.provisionReads == 0

        where:
        aliases                             | reason
        null                                | INVALID_SELECTOR_VALUE
        []                                  | INVALID_SELECTOR_VALUE
        [null]                              | INVALID_SELECTOR_VALUE
        ['sensitive value']                 | INVALID_SELECTOR_VALUE
        ['x' * 257]                         | INVALID_SELECTOR_VALUE
        ["${'interpolated'}"]                | INVALID_SELECTOR_VALUE
        ['duplicate', 'duplicate']          | DUPLICATE_SELECTOR_KEY
    }

    interface AliasSource<T> {
        List<T> getKeys()
    }

    interface NamedOwner extends AliasSource<String> {
        @Provides(from = 'keys') String first()
        @Provides(from = 'keys') CharSequence second()
    }

    static class Owner implements NamedOwner {
        List<String> aliases = ['first', 'group/second']
        final String label = new String('provided')
        int selectorReads
        int provisionReads

        @Override List<String> getKeys() { selectorReads++; aliases }
        @Override String first() { provisionReads++; label }
        @Override CharSequence second() { provisionReads++; label }
    }

    interface MissingSelector {
        @Provides(from = 'keys') String offer()
    }

    static class MissingOnOwner implements MissingSelector {
        String getKeys() { 'alias' }
        @Override String offer() { 'value' }
    }

    static class StaticSelector {
        static String getKeys() { 'alias' }
        @Provides(from = 'keys') String offer() { 'value' }
    }

    static class PathSelector {
        @Provides(from = 'nested.keys') String offer() { 'value' }
    }

    static class BothSources {
        String getKeys() { 'alias' }
        @Provides(value = 'fixed', from = 'keys') String offer() { 'value' }
    }

    static class RawSelector {
        List getKeys() { ['alias'] }
        @Provides(from = 'keys') String offer() { 'value' }
    }

    static class WildcardSelector {
        List<? extends CharSequence> getKeys() { ['alias'] }
        @Provides(from = 'keys') String offer() { 'value' }
    }

    static class ArraySelector {
        String[] getKeys() { ['alias'] as String[] }
        @Provides(from = 'keys') String offer() { 'value' }
    }
}
