// SPDX-License-Identifier: Apache-2.0
package io.schelm.testing

import io.schelm.api.KafkaDeploymentInput
import io.schelm.api.ModelFileLoader
import spock.lang.*
import java.nio.charset.MalformedInputException
import java.nio.charset.StandardCharsets

class ModelFixturesSpec extends Specification {
    @TempDir File temporary

    def 'classpath resource and File reject malformed UTF-8 rather than admit replacement characters'() {
        given:
        File source = new File(temporary, 'fixture.yaml')
        source.withOutputStream { output ->
            output.write("userName: 'bad".getBytes(StandardCharsets.UTF_8))
            output.write([0xc3, 0x28] as byte[])
            output.write("'\n".getBytes(StandardCharsets.UTF_8))
        }
        def loader = new URLClassLoader([temporary.toURI().toURL()] as URL[], getClass().classLoader)
        when:
        ModelFixtures.yamlResource(KafkaDeploymentInput, loader, 'fixture.yaml', 'fixture')
        then:
        def resourceFailure = thrown(IllegalArgumentException)
        resourceFailure.cause instanceof MalformedInputException
        resourceFailure.message.contains(source.toURI().toURL().toExternalForm())
        when:
        ModelFileLoader.load(KafkaDeploymentInput, source)
        then:
        def fileFailure = thrown(IllegalArgumentException)
        fileFailure.message.contains(source.absolutePath)
        when:
        source.setText("userName: 'Grüße'\n", 'UTF-8')
        def resource = ModelFixtures.yamlResource(KafkaDeploymentInput, loader, 'fixture.yaml', 'fixture')
        def file = ModelFileLoader.load(KafkaDeploymentInput, source)
        then:
        resource.applicationId == 'fixture'
        resource.userName == 'Grüße'
        file.applicationId == resource.applicationId
        file.userName == resource.userName
        cleanup:
        loader.close()
    }
}
