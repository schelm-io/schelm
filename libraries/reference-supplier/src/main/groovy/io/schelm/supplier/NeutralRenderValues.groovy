// SPDX-License-Identifier: Apache-2.0
package io.schelm.supplier

import io.schelm.api.PackageMetadata
import io.schelm.renderexec.RunKey
import io.schelm.renderer.ConfigMapProjection
import io.schelm.renderer.StrimziKafkaTopic
import io.schelm.renderer.StrimziKafkaUser
import io.schelm.targets.yaml.ManifestYaml
import groovy.transform.CompileStatic

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** Completed configuration and resolved names for the neutral Supplier recipe. */
@CompileStatic
final class NeutralRenderValues {
    static final RunKey<NeutralRenderValues> CONFIG = new RunKey<>('standard-supplier/neutral-config', NeutralRenderValues)

    final String configMapName
    final Map<String, String> configEntries
    final Map<String, String> names
    final List<StrimziKafkaTopic> topics
    final StrimziKafkaUser user
    final String configHash
    final boolean kafkaEnabled = true

    static NeutralRenderValues prepare(PackageMetadata metadata, SupplierEnvironment environment, NeutralApplication model) {
        Map kafka = SupplierKafkaProjection.resolve(metadata, environment, model)
        complete(metadata, environment, kafka, model.config)
    }

    /** The Application supplies its own settings before completion and hashing. */
    static NeutralRenderValues complete(PackageMetadata metadata, SupplierEnvironment environment, Map kafka,
                                        Map<String, String> applicationConfig) {
        Map<String, String> completed = new LinkedHashMap<>(applicationConfig)
        contribute(completed, 'PLATFORM_ZONE', environment.platform.zone)
        contribute(completed, 'DEAD_LETTER_TOPIC', ((Map<String, String>) kafka.get('names')).get('deadLetter'))
        new NeutralRenderValues(ConfigMapProjection.runtimeName(metadata.id), completed, kafka)
    }

    private static void contribute(Map<String, String> settings, String key, String value) {
        if (settings.containsKey(key)) throw new IllegalArgumentException("Duplicate neutral configuration setting: $key")
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Required neutral configuration setting: $key")
        settings.put(key, value)
    }

    private NeutralRenderValues(String configMapName, Map<String, String> completed, Map kafka) {
        this.configMapName = configMapName
        this.configEntries = Collections.unmodifiableMap(new LinkedHashMap<>(completed))
        this.names = Map.copyOf((Map<String, String>) kafka.get('names'))
        this.topics = List.copyOf((List<StrimziKafkaTopic>) kafka.get('topics'))
        this.user = (StrimziKafkaUser) kafka.get('user')
        // This Supplier hashes its sorted configuration tree. Workload settings and final YAML stay outside that policy.
        byte[] content = ManifestYaml.dump(new TreeMap<>(configEntries)).getBytes(StandardCharsets.UTF_8)
        this.configHash = HexFormat.of().formatHex(MessageDigest.getInstance('SHA-256').digest(content))
    }
}
