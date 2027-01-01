// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import io.schelm.artifact.Artifact
import io.schelm.artifact.ArtifactSnapshot
import io.schelm.targets.yaml.KubernetesDuplicateCheck
import spock.lang.Specification

import static io.schelm.artifact.ArtifactChecks.Status.UNCHECKABLE
import static io.schelm.artifact.ArtifactChecks.Status.VIOLATION
import static io.schelm.targets.yaml.KubernetesDuplicateCheck.Scope.CLUSTER
import static io.schelm.targets.yaml.KubernetesDuplicateCheck.Scope.NAMESPACED

class KubernetesAggregateCheckSpec extends Specification {
    private static final def KIND = new KubernetesDuplicateCheck.GroupKind('records.example', 'Record')

    def 'aggregate checks effective namespaces using each artifact position (#scenario)'() {
        given:
        def left = inputs(leftDefault)
        def right = inputs(rightDefault)
        def checker = new KubernetesDuplicateCheck()
        def snapshot = new ArtifactSnapshot([
                yaml('records-api/a.yaml', 'shared', leftNamespace, 'v1'),
                new Artifact('notes.txt', 'text/plain', 'release notes', []),
                yaml('records-store/b.yaml', rightName, rightNamespace, 'v2')
        ], [])

        when:
        def report = checker.aggregateReport(snapshot, new KubernetesDuplicateCheck.AggregateInputs(
                [(0): [left], (2): [right]]))
        def findings = report.findings()

        then:
        if (code == null) {
            assert findings.empty
            assert report.diagnostics().isEmpty()
        } else {
            assert findings*.code() == [code]
            assert findings.first().status() == VIOLATION
            assert findings.first().locations()*.artifactPosition() == [0, 2]
            assert findings.first().locations()*.documentPosition() == [0, 0]
            def fact = report.diagnostics()[findings.first()]
            if (code == 'CONFLICTING_DEFAULT_NAMESPACE') {
                assert fact == new KubernetesDuplicateCheck.FallbackNamespaces(leftDefault, rightDefault)
            } else {
                assert fact == new KubernetesDuplicateCheck.DuplicateIdentity('records.example', 'Record', 'common', 'shared')
            }
        }

        where:
        scenario                             | leftNamespace | rightNamespace | leftDefault | rightDefault | rightName | code
        'absent and empty use same fallback' | null          | ''             | 'common'    | 'common'     | 'other'   | null
        'different used fallbacks'           | ''            | null           | 'first'     | 'second'     | 'other'   | 'CONFLICTING_DEFAULT_NAMESPACE'
        'version-independent duplicate'     | null          | ''             | 'common'    | 'common'     | 'shared'  | 'DUPLICATE_RESOURCE'
        'explicit namespaces differ'        | 'first'       | 'second'       | 'unused-a'  | 'unused-b'   | 'shared'  | null
        'explicit namespace and fallback'   | 'first'       | null           | 'unused-a'  | 'second'     | 'shared'  | null
        'explicit overrides default'        | ''            | 'common'       | 'common'    | 'unused-b'   | 'shared'  | 'DUPLICATE_RESOURCE'
    }

    def 'scope conflict blocks identity comparison while cluster resources ignore defaults'() {
        given:
        def snapshot = new ArtifactSnapshot([
                yaml('records-api/a.yaml', 'shared', null, 'v1'),
                yaml('records-store/b.yaml', 'shared', '', 'v2')
        ], [])
        def checker = new KubernetesDuplicateCheck()
        def left = inputs('first', CLUSTER)

        when:
        def findings = checker.checkAggregate(snapshot, new KubernetesDuplicateCheck.AggregateInputs(
                [(0): [left], (1): [inputs('second', rightScope)]]))

        then:
        findings*.code() == [code]
        findings*.status() == [status]
        findings.first().locations()*.path() == ['records-api/a.yaml', 'records-store/b.yaml']

        where:
        rightScope | code                  | status
        NAMESPACED | 'CONFLICTING_SCOPE'   | UNCHECKABLE
        CLUSTER    | 'DUPLICATE_RESOURCE' | VIOLATION
    }

    def 'aggregate fails closed for uncheckable authority or identity context (#code)'() {
        given:
        def valid = inputs('common')
        def snapshot = new ArtifactSnapshot([
                yaml('records-api/a.yaml', 'shared', '', 'v1'),
                yaml('records-store/b.yaml', 'shared', null, 'v2'),
                yaml('records-store/c.yaml', 'shared', null, 'v2')
        ], [])

        when:
        def findings = new KubernetesDuplicateCheck().checkAggregate(snapshot,
                new KubernetesDuplicateCheck.AggregateInputs([(0): candidates, (1): [valid], (2): [valid]]))

        then: 'incomplete authority never produces a partial duplicate diagnosis'
        findings*.code() == [code]
        findings*.status() == [UNCHECKABLE]
        findings.first().locations()*.path() == ['records-api/a.yaml']

        where:
        candidates                                         | code
        []                                                 | 'TARGET_AUTHORITY'
        [inputs('common'), inputs('common')]               | 'TARGET_AUTHORITY'
        [new KubernetesDuplicateCheck.Inputs([:], 'test')] | 'MISSING_SCOPE'
        [inputs(null)]                                     | 'MISSING_NAMESPACE'
    }

    private static KubernetesDuplicateCheck.Inputs inputs(String fallback,
            KubernetesDuplicateCheck.Scope scope = NAMESPACED) {
        new KubernetesDuplicateCheck.Inputs([(KIND): scope], fallback)
    }

    private static Artifact yaml(String path, String name, String namespace, String apiVersion) {
        String metadata = namespace == null ? "name: ${name}" : "name: ${name}, namespace: '${namespace}'"
        new Artifact(path, 'application/yaml', "apiVersion: records.example/${apiVersion}\nkind: Record\nmetadata: {${metadata}}\n", [])
    }
}
