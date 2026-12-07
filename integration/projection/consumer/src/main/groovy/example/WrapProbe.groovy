// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.TypeChecked

class WrapProbe {
    static void verify() {
        def original = new LiveEndpoint(host: 'initial')
        def model = new DeliveryModel(label: 'original', route: new DeliveryRoute(endpoint: original))
        def wrapped = new WrappedDelivery(model)
        def baseline = new HandwrittenDeliveryForwarding(model)

        WrapRegression.verify(wrapped, model)
        assert wrapped.label == baseline.label
        assert typedSummary(wrapped) == baseline.describe('db:')
        assert wrapped.host == baseline.host
        assert wrapped.borrowedEndpoint.is(original)
        assert wrapped.snapshot.endpoint.is(original)
        assert wrapped.snapshot.host == 'initial'
        assert wrapped.capturedLabel == 'original'
        wrapped.localNote = 'ordinary'
        assert wrapped.localNote == 'ordinary'
        assert !WrappedDelivery.declaredFields*.name.any { it in ['root', 'endpoint'] }
        assert !WrappedDelivery.methods*.name.any { it in ['setLabel', 'setHost'] }
        assert WrappedDelivery.getMethod('getLabel').returnType == String
        assert WrappedDelivery.getMethod('getHost').returnType == String
        assert WrappedDelivery.getMethod('describe', String).returnType == String
        assert WrappedDelivery.getMethod('renameLabel', String).returnType == Void.TYPE

        model.label = 'later'
        assert wrapped.label == 'later'
        assert wrapped.capturedLabel == 'original'
        wrapped.renameLabel('through method')
        assert model.label == 'through method'
        assert wrapped.label == baseline.label

        wrapped.borrowedEndpoint.host = 'borrowed edit'
        assert wrapped.host == 'borrowed edit'
        assert original.host == 'borrowed edit'
        assert wrapped.snapshot.host == 'initial'

        def replacement = new LiveEndpoint(host: 'replacement')
        model.route = new DeliveryRoute(endpoint: replacement)
        assert wrapped.host == 'replacement'
        assert wrapped.describe('db:') == baseline.describe('db:')
        assert wrapped.borrowedEndpoint.is(original)
        assert wrapped.snapshot.endpoint.is(original)

        verifyFailures(wrapped, model, replacement)
        verifyDynamicDispatch()
    }

    @TypeChecked
    private static String typedSummary(WrappedDelivery view) {
        view.describe('db:')
    }

    private static void verifyFailures(WrappedDelivery wrapped, DeliveryModel model, LiveEndpoint endpoint) {
        def getterFailure = new IOException('test getter failure')
        endpoint.getterFailure = getterFailure
        assert failForwarding('example.WrappedDelivery.getHost') { wrapped.host }.is(getterFailure)
        endpoint.getterFailure = null
        def methodFailure = new IOException('test method failure')
        endpoint.methodFailure = methodFailure
        assert failForwarding('example.WrappedDelivery.describe') { wrapped.describe('db:') }.is(methodFailure)
        endpoint.methodFailure = null

        model.route.endpoint = null
        assert failForwarding('example.WrappedDelivery.getHost') { wrapped.host }.message == 'path segment endpoint is null'
        model.route = null
        assert failForwarding('example.WrappedDelivery.getHost') { wrapped.host }.message == 'path segment route is null'

        def nullRoot = new RootDeliveryView(null)
        assert failForwarding('example.RootDeliveryView.getLabel') { nullRoot.label }.message == "root donor 'donor' is null"
    }

    private static Throwable failForwarding(String member, Closure<?> access) {
        try {
            access()
        } catch (IllegalStateException failure) {
            assert failure.message == "Forwarding ${member} failed"
            return failure.cause
        }
        throw new AssertionError('expected forwarding failure')
    }

    private static void verifyDynamicDispatch() {
        LiveEndpoint.metaClass.describe = { String prefix -> prefix + 'intercepted' }
        LiveEndpoint.metaClass.getHost = { -> 'dynamic host' }
        try {
            def endpoint = new LiveEndpoint(host: 'ignored')
            def view = new WrappedDelivery(new DeliveryModel(label: 'base', route: new DeliveryRoute(endpoint: endpoint)))
            assert view.host == 'dynamic host'
            assert view.describe('db:') == 'db:intercepted'
        } finally {
            GroovySystem.metaClassRegistry.removeMetaClass(LiveEndpoint)
        }
    }
}

class HandwrittenDeliveryForwarding {
    private final DeliveryModel donor

    HandwrittenDeliveryForwarding(DeliveryModel donor) { this.donor = donor }

    String getLabel() { donor.label }

    String getHost() { donor.route.endpoint.host }

    String describe(String prefix) { donor.route.endpoint.describe(prefix) }
}
