// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.TypeChecked

import java.time.Duration

class RetryProbe {
    @TypeChecked
    private static RetryProjection construct(RetryInput input) {
        new RetryProjection(input)
    }

    static void verify() {
        def donor = new RetryInput(retryDelaySeconds: 3, endpoint: new LiveEndpoint(host: 'broker'))
        def result = construct(donor)
        assert result.input.is(donor) && donor.calls == 1 && donor.seenHost == 'broker'
        assert result.configuredDelay == Duration.ofSeconds(3)
        assert result.initialDelay == result.configuredDelay && result.maxDelay == Duration.ofSeconds(6)
        assert !RetryProjection.declaredMethods*.name.contains('initializeRetry')
        assert !result.metaClass.respondsTo(result, 'initializeRetry')
        result.localNote = 'editable'
        donor.retryDelaySeconds = 20
        donor.endpoint.host = 'another'
        assert result.localNote == 'editable'
        assert result.endpoint.host == 'broker' && result.maxDelay == Duration.ofSeconds(6)
        assert donor.calls == 1

        def failure = new IllegalStateException('retry window failed')
        RetryInput.metaClass.retryWindow = { Duration delay, String host ->
            assert delay == Duration.ofSeconds(20) && host == 'another'
            new RetryWindow(Duration.ofSeconds(11))
        }
        try {
            assert construct(new RetryInput(retryDelaySeconds: 20,
                    endpoint: new LiveEndpoint(host: 'another'))).maxDelay == Duration.ofSeconds(22)
            RetryInput.metaClass.retryWindow = { Duration delay, String host -> throw failure }
            try {
                construct(new RetryInput(retryDelaySeconds: 20, endpoint: new LiveEndpoint(host: 'another')))
                throw new AssertionError('Expected the original hook failure')
            } catch (IllegalStateException actual) {
                assert actual.is(failure)
            }
        } finally {
            GroovySystem.metaClassRegistry.removeMetaClass(RetryInput)
        }
    }
}
