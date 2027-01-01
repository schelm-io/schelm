// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import groovy.transform.CompileStatic
import io.schelm.artifact.Artifact
import io.schelm.artifact.ArtifactChecks
import io.schelm.artifact.ArtifactSnapshot
import io.schelm.postprocess.ContributionProcessor.Transformation
import io.schelm.renderexec.ContributionLedger.Origin
import io.schelm.renderplan.InputRoot
import io.schelm.renderplan.SourceIdentity
import io.schelm.targets.yaml.KubernetesDuplicateCheck
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Path

class ReleaseArtifactsSpec extends Specification {
    private static final String HEAD = 'apiVersion: v1\nkind: ConfigMap\nmetadata: {name: '
    private static final KubernetesDuplicateCheck.Inputs SCOPES = new KubernetesDuplicateCheck.Inputs(
            [(new KubernetesDuplicateCheck.GroupKind('', 'ConfigMap')): KubernetesDuplicateCheck.Scope.NAMESPACED], 'test')

    @TempDir Path root

    def 'group preserves output and maps aggregate document failures to real member sources'() {
        given:
        def first = origin('first')
        def second = origin('second')
        def third = origin('third')
        String doc = HEAD + 'unique}\n'
        String duplicate = HEAD + 'shared}\n'
        String bundle = doc + '---\n' + duplicate
        def spans = [new Artifact.OriginSpan(0, doc.length(), [first]),
                     new Artifact.OriginSpan(doc.length(), bundle.length(), [second])]
        def yaml = new Artifact('application.yaml', 'application/yaml', bundle, [first, second], spans)
        def notes = new Artifact('readme.txt', 'text/plain', 'release note\n', [third])
        def steps = [new Transformation('owner', first), new Transformation('owner', second)]
        def input = new ArtifactSnapshot([yaml], steps)
        def group = new ReleaseArtifacts()
        group.add('records-api', input, [SCOPES])
        group.add('records-notes', new ArtifactSnapshot([notes], []), [])

        when:
        def finished = group.finish()

        then:
        finished.sources() == [new ReleaseArtifacts.Source('records-api', 'application.yaml'),
                               new ReleaseArtifacts.Source('records-notes', 'readme.txt')]
        finished.snapshot().artifacts() == [
                new Artifact('records-api/application.yaml', yaml.mediaType(), yaml.content(), yaml.origins(), spans),
                new Artifact('records-notes/readme.txt', notes.mediaType(), notes.content(), notes.origins())]
        finished.snapshot().transformations() == steps
        input.artifacts().first().path() == 'application.yaml'

        when:
        def store = new Artifact('different.yaml', 'application/yaml', duplicate, [third])
        group.add('records-store', new ArtifactSnapshot([store], []), [SCOPES])
        group.finish()

        then:
        def failure = thrown(ArtifactChecks.CheckFailure)
        def finding = failure.report().findings().first()
        finding.code() == 'DUPLICATE_RESOURCE'
        finding.locations()*.path() == ['records-api/application.yaml', 'records-store/different.yaml']
        finding.locations()*.documentPosition() == [1, 0]
        finding.locations()*.origins() == [[second], [third]]
    }

    def 'portable root aliases conflict even when their artifacts have different names'() {
        given:
        def group = new ReleaseArtifacts()
        group.add('Records-Store', text('api.txt'), [])
        group.add('records-store', text('store.txt'), [])

        when:
        group.finish()

        then:
        def failure = thrown(ArtifactChecks.CheckFailure)
        failure.report().findings()*.code() == ['RELEASE_ROOT_CONFLICT']
        failure.report().findings().first().locations()*.path() == ['Records-Store/api.txt', 'records-store/store.txt']
    }

    def 'same-named checker and Inputs from a foreign class space cannot establish target authority'() {
        given:
        URL targetJar = KubernetesDuplicateCheck.protectionDomain.codeSource.location
        def loader = new TargetClassSpace(targetJar)
        Class<?> foreignChecker = loader.loadClass(KubernetesDuplicateCheck.name)
        Class<?> foreignInputs = loader.loadClass(KubernetesDuplicateCheck.Inputs.name)
        def foreignKind = loader.loadClass(KubernetesDuplicateCheck.GroupKind.name)
                .getConstructor(String, String).newInstance('', 'ConfigMap')
        def foreignScope = loader.loadClass(KubernetesDuplicateCheck.Scope.name).getField('NAMESPACED').get(null)
        def foreignRequest = new ArtifactChecks.Request(foreignChecker.getConstructor().newInstance(),
                foreignInputs.getConstructor(Map, String).newInstance([(foreignKind): foreignScope], 'test'))
        Map mixedScopes = SCOPES.scopes() + [(foreignKind): foreignScope,
                (new KubernetesDuplicateCheck.GroupKind('', 'Unused')): foreignChecker]
        def exactInputsWithForeignEntries = new KubernetesDuplicateCheck.Inputs(mixedScopes, 'test')
        def snapshot = new ArtifactSnapshot([
                new Artifact('application.yaml', 'application/yaml', HEAD + 'record}\n', [])
        ], [])
        def trusted = new ArtifactChecks.Request(new KubernetesDuplicateCheck(), exactInputsWithForeignEntries)

        expect:
        foreignChecker != KubernetesDuplicateCheck
        foreignInputs != KubernetesDuplicateCheck.Inputs
        ArtifactChecks.check(snapshot, [foreignRequest, trusted]).passed()
        ReleaseArtifacts.targetInputs([foreignRequest]).empty
        ReleaseArtifacts.targetInputs([trusted, foreignRequest]) == [SCOPES]
        !ReleaseArtifacts.targetInputs([trusted]).first().is(exactInputsWithForeignEntries)

        cleanup:
        loader.close()
    }

    private Origin origin(String id) {
        String path = id + '.render.groovy'
        new Origin(new SourceIdentity(new InputRoot(id, root), path, root.resolve(path).toUri()),
                'script', 0, 0, 'ConfigMap', 0)
    }

    private static ArtifactSnapshot text(String... paths) {
        new ArtifactSnapshot(paths.collect { new Artifact(it, 'text/plain', 'complete', []) }, [])
    }

    @CompileStatic
    private static final class TargetClassSpace extends URLClassLoader {
        TargetClassSpace(URL url) { super([url] as URL[], KubernetesDuplicateCheck.classLoader) }

        @Override protected Class<?> loadClass(String name, boolean resolve) {
            if (name.startsWith('io.schelm.targets.yaml.')) {
                Class<?> type = findLoadedClass(name) ?: findClass(name)
                if (resolve) resolveClass(type)
                return type
            }
            super.loadClass(name, resolve)
        }
    }
}
