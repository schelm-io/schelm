// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets

import spock.lang.Specification

class TargetResourceWireSpec extends Specification {
    static final String ORIGINAL = '0000000000000000000000000000000000000000000000000000000000000000'
    static final String OTHER = '1111111111111111111111111111111111111111111111111111111111111111'

    def 'derives immutable resource identity in lexical order without payload presence'() {
        given:
        def target = new SpecializedResource()

        expect:
        def document = TargetWire.document(target)
        document == [apiVersion: 'example.io/v1', enabled: false, kind: 'Probe', note: null]
        document.keySet().toList() == ['apiVersion', 'enabled', 'kind', 'note']
        TargetWire.fields(target.class)*.name == ['enabled', 'note', 'optional']

        when:
        TargetWire.presence(target, 'kind')

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Unknown selected field kind'
    }

    def 'rejects invalid typed declarations before any payload getter is read'() {
        when:
        TargetWire.document(type.getConstructor().newInstance())

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(diagnostic)

        where:
        type                 | diagnostic
        UnannotatedResource  | 'directly declare @TargetResource'
        BadVersion           | 'Invalid TargetResource GVK'
        BadKind              | 'Invalid TargetResource GVK'
        BadDigest            | 'Invalid TargetResource schemaSha256'
        WrongGvk             | 'GVK differs from annotated ancestor'
        WrongScope           | 'scope differs from annotated ancestor'
        WrongDigest          | 'schemaSha256 differs from annotated ancestor'
        BehindUnannotated    | 'GVK differs from annotated ancestor'
        DirectCollision      | "reserved wire name 'kind'"
        InheritedCollision   | "reserved wire name 'apiVersion'"
    }

    def 'unannotated payload can use ordinary kind and apiVersion fields'() {
        expect:
        TargetWire.document(new OrdinaryPayload()) == [kind: 'Probe']
    }
}

@TargetResource(apiVersion = 'example.io/v1', kind = 'Probe', scope = TargetResource.Scope.NAMESPACED, schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class DeclaredResource extends WireChild {}

@TargetResource(apiVersion = 'example.io/v1', kind = 'Probe', scope = TargetResource.Scope.NAMESPACED, schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class SpecializedResource extends DeclaredResource {}

class UnannotatedResource extends DeclaredResource {}

@TargetResource(apiVersion = ' example.io/v1', kind = 'Probe', scope = TargetResource.Scope.NAMESPACED, schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class BadVersion extends WireChild {}

@TargetResource(apiVersion = 'example.io/v1', kind = ' ', scope = TargetResource.Scope.NAMESPACED, schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class BadKind extends WireChild {}

@TargetResource(apiVersion = 'example.io/v1', kind = 'Probe', scope = TargetResource.Scope.NAMESPACED, schemaSha256 = 'invalid')
class BadDigest extends WireChild {}

@TargetResource(apiVersion = 'example.io/v2', kind = 'Probe', scope = TargetResource.Scope.NAMESPACED, schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class WrongGvk extends DeclaredResource {}

@TargetResource(apiVersion = 'example.io/v1', kind = 'Probe', scope = TargetResource.Scope.CLUSTER, schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class WrongScope extends DeclaredResource {}

@TargetResource(apiVersion = 'example.io/v1', kind = 'Probe', scope = TargetResource.Scope.NAMESPACED, schemaSha256 = TargetResourceWireSpec.OTHER)
class WrongDigest extends DeclaredResource {}

@TargetResource(apiVersion = 'example.io/v1', kind = 'Other', scope = TargetResource.Scope.NAMESPACED, schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class BehindUnannotated extends UnannotatedResource {}

class OrdinaryPayload {
    @TargetField(name = 'apiVersion', operation = 'apiAlias', presence = 'absent', schemaPath = '/apiVersion',
        shape = FieldShape.SCALAR, valueType = String)
    String apiAlias
    @TargetField(name = 'kind', operation = 'kind', presence = 'present', schemaPath = '/kind',
        shape = FieldShape.SCALAR, valueType = String)
    String kind = 'Probe'
    PresenceState getAbsent() { PresenceState.ABSENT }
    PresenceState getPresent() { PresenceState.VALUE }
}

@TargetResource(apiVersion = 'example.io/v1', kind = 'Probe', scope = TargetResource.Scope.NAMESPACED, schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class InheritedCollision extends OrdinaryPayload {}

@TargetResource(apiVersion = 'example.io/v1', kind = 'Probe', scope = TargetResource.Scope.NAMESPACED, schemaSha256 = TargetResourceWireSpec.ORIGINAL)
class DirectCollision {
    @TargetField(name = 'kind', operation = 'alias', presence = 'present', schemaPath = '/kind',
        shape = FieldShape.SCALAR, valueType = String)
    String alias = 'Probe'
    PresenceState getPresent() { PresenceState.VALUE }
}
