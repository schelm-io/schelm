// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.NoSuchFileException

class YamlDuplicateKeysSpec extends Specification {
    @TempDir File directory

    def 'duplicate YAML #position members reject before mapping values are lost'() {
        given:
        File source = new File(directory, 'client.yaml')
        source.text = text

        when:
        ModelFileLoader.load(KafkaDeploymentInput, source)

        then:
        IllegalArgumentException failure = thrown()
        failure.message.contains(source.absolutePath)
        failure.message.contains('duplicate')

        where:
        position     | text
        'root'       | "userName: first\n'userName': second\n"
        'owned body' | "credentialSecret:\n  name: first\n  name: second\n  key: password\n"
        'data map'   | "labels:\n  team: first\n  team: second\n"
    }

    def 'duplicate input rejects before construction or any authored operation'() {
        given:
        LoaderTrace.events.clear()
        File source = new File(directory, 'input.yaml')
        source.text = 'note: first\nnote: second\n'
        def facts = KafkaFacts.Create.With(clusterName: 'selected')

        when:
        ModelFileLoader.load(LoaderInput, source, [facts: facts])

        then:
        thrown(IllegalArgumentException)
        LoaderTrace.events.empty
    }

    def 'source-labelled file decoding rejects an early duplicate without buffering the rest of the file'() {
        given:
        File source = new File(directory, 'large.yaml')
        new RandomAccessFile(source, 'rw').withCloseable {
            it.write('note: first\nnote: second\n'.getBytes('UTF-8'))
            // Pad beyond the parser's initial read before extending the sparse tail.
            it.write(('# padding\n' * 2048).getBytes('UTF-8'))
            it.setLength(Integer.MAX_VALUE + 1L)
        }

        when:
        ModelFileLoader.readYaml(source.toPath(), 'defaults/large.yaml')

        then:
        def malformed = thrown(StructuredInputProblem)
        malformed.source() == 'defaults/large.yaml'
        malformed.line() == 2
        malformed.column() > 0
    }

    def 'source-labelled file decoding preserves actual access exceptions and projects malformed UTF-8'() {
        given:
        def source = directory.toPath().resolve('layer.yaml')

        when:
        ModelFileLoader.readYaml(source, 'defaults/layer.yaml')

        then:
        thrown(NoSuchFileException)

        when:
        ModelFileLoader.readYaml(directory.toPath(), 'defaults/layer.yaml')

        then:
        thrown(IOException)

        when:
        Files.write(source, [0xC3, 0x28] as byte[])
        ModelFileLoader.readYaml(source, 'defaults/layer.yaml')

        then:
        def malformed = thrown(StructuredInputProblem)
        malformed.source() == 'defaults/layer.yaml'
        malformed.line() > 0
    }
}
