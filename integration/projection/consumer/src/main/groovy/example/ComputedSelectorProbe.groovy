// SPDX-License-Identifier: Apache-2.0
package example

import java.lang.reflect.Modifier
import java.time.Duration

class ComputedSelectorProbe {
    static void verify() {
        def endpoint = new LiveEndpoint(host: 'db')
        def topic = new ResolvedTopic(physicalName: 'one')
        def inputs = new ComputedInputs(retryDelaySeconds: 7, portText: '8080',
                endpoint: endpoint, configuredTopics: [topic])
        def result = new ComputedConfig(inputs)

        assert result.app.is(inputs)
        assert result.retryDelay == Duration.ofSeconds(7)
        assert result.port == 8080 && result.portNumber == new BigInteger('8080')
        assert result.retryBudget == 14L && result.offset == 0
        assert !result.missingPort
        assert result.label == 'configured-8080' && result.status == '8080:ready'
        assert result.targets.is(inputs.lastReturnedTopics)
        assert !result.targets.is(inputs.configuredTopics) && result.targets[0].is(topic)
        assert result.endpoint.endpoint.is(endpoint) && result.endpoint.host == 'db'
        assert Modifier.isFinal(ComputedConfig.getDeclaredField('retryDelay').modifiers)
        assert ComputedConfig.getMethod('getRetryDelay').returnType == Duration
        assert !ComputedConfig.methods*.name.contains('setRetryDelay')

        inputs.retryDelaySeconds = 0
        inputs.portText = '0'
        inputs.configuredTopics.clear()
        assert result.retryDelay == Duration.ofSeconds(7) && result.targets == [topic]
        def zero = new ComputedConfig(inputs)
        assert zero.retryDelay == Duration.ZERO && zero.retryBudget == 0L && zero.port == 0

        ComputedInputs.metaClass.renderLabel = { -> 'runtime override' }
        try {
            def dynamic = new ComputedConfig(new ComputedInputs(portText: '7',
                    endpoint: endpoint, configuredTopics: []))
            assert dynamic.label == 'runtime override'
        } finally {
            GroovySystem.metaClassRegistry.removeMetaClass(ComputedInputs)
        }

        try {
            new ComputedConfig(new ComputedInputs(portText: 'invalid',
                    endpoint: endpoint, configuredTopics: []))
            assert false : 'expected explicit conversion to fail'
        } catch (NumberFormatException expected) {
            assert expected.message.contains('invalid')
        }
    }
}
