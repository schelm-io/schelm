// SPDX-License-Identifier: Apache-2.0
import io.schelm.api.KafkaCredentialManagement

registryBasePath 'registry.test.example.com/apps'
resourceClasses {
    resourceClass('LOW') { cpu '125m'; memory '256Mi' }
    resourceClass('MEDIUM') {
        cpu '250m'
        memory '512Mi'
        maxMemory '768Mi'
        jvm { initialRamPercentage 50; maxRamPercentage 75 }
    }
    resourceClass('LARGE') { cpu '500m'; memory '1Gi' }
}
messaging {
    templateTopicNaming '{application}-{topic}'
    userNaming '{application}-{environment}-kafka'
    consumerGroupNaming '{user}-cg'
    credentialManagement KafkaCredentialManagement.PLATFORM_GENERATED
    bootstrapServers 'kafka-bootstrap.kafka-test.svc:9093'
    clusterName 'test-kafka'
    topicReplicas 1
}
database { host 'postgres-test.database.svc'; port 5432 }
auditDatabase { host 'postgres-audit-test.database.svc'; port 5432 }
network { baseDomain 'test.example.com' }
vault { address 'https://vault.example.com'; root 'applications/test' }
kafkaDeployments {
    kafkaDeployment('order-service') {
        userName 'order-test-client'
        consumerGroupName 'order-test-consumers'
        topicResourceNames cancellationTopic: 'order-test-cancellations'
        labels 'app.kubernetes.io/part-of': 'order-test'
    }
}
