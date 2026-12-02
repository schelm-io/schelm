// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import io.schelm.artifact.*
import spock.lang.Specification

class YamlStdoutSpec extends Specification {
    def 'stdout requires exactly one YAML artifact and never drops another result'() {
        when:
        YamlStdout.content(new ArtifactSnapshot(artifacts, java.util.List.of()))
        then:
        thrown(IllegalArgumentException)
        where:
        artifacts << [[], [artifact('first.yaml', 'application/yaml'), artifact('second.yaml', 'application/yaml')],
                      [artifact('report.txt', 'text/plain')]]
    }
    def 'one YAML artifact is returned intact'() {
        expect:
        YamlStdout.content(new ArtifactSnapshot([artifact('application.yaml', 'application/yaml')], java.util.List.of())) == 'finished\n'
    }
    private static Artifact artifact(String path, String media) { new Artifact(path, media, 'finished\n', []) }
}
