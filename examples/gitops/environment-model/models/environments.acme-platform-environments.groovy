// SPDX-License-Identifier: Apache-2.0
import io.schelm.supplier.SupplierEnvironment
import io.schelm.api.KafkaCredentialManagement
import groovy.transform.BaseScript

// The caller supplies the EnvironmentProvider factory.
@BaseScript DelegatingScript modelScript

def defaultEnvironment = SupplierEnvironment.Create.Template.With {
    messaging {
        templateTopicNaming '{application}-{topic}'
        userNaming '{application}-{environment}-kafka'
        consumerGroupNaming '{user}-cg'
        credentialManagement KafkaCredentialManagement.PLATFORM_GENERATED
    }
    database { port 5432 }
    vault { address 'https://vault.example.com' }
}

environments(defaultEnvironment) {
    environment(SupplierEnvironment, 'test') {
        registryBasePath 'registry.test.example.com/apps'
        resourceClasses {
            resourceClass('LOW') { cpu '125m'; memory '256Mi' }
            resourceClass('MEDIUM') {
                cpu '250m'
                memory '512Mi'
                maxMemory '768Mi'
                jvm {
                    initialRamPercentage 50
                    maxRamPercentage 75
                }
            }
            resourceClass('LARGE') { cpu '500m'; memory '1Gi' }
        }
        messaging {
            bootstrapServers 'kafka-bootstrap.kafka-test.svc:9093'
            clusterName 'test-kafka'
            topicReplicas 1
        }
        database { host 'postgres-test.database.svc' }
        network { baseDomain 'test.example.com' }
        vault { root 'applications/test' }
    }

    environment(SupplierEnvironment, 'prod') {
        registryBasePath 'registry.prod.example.com/apps'
        resourceClasses {
            resourceClass('LOW') { cpu '500m'; memory '1Gi' }
            resourceClass('MEDIUM') {
                cpu '1'
                memory '2Gi'
                nodeSelector 'application'
                jvm {
                    initialRamPercentage 50
                    maxRamPercentage 75
                }
            }
            resourceClass('LARGE') {
                cpu '2'
                memory '4Gi'
                nodeSelector 'application-large'
            }
        }
        messaging {
            bootstrapServers 'kafka-bootstrap.kafka-prod.svc:9093'
            clusterName 'prod-kafka'
            topicReplicas 3
        }
        database { host 'postgres-prod.database.svc' }
        network { baseDomain 'example.com' }
        vault { root 'applications/prod' }
    }
}
