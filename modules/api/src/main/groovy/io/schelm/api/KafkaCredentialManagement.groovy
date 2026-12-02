// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

/**
 * Operator policy for Kafka client credentials.
 *
 * <p>The concrete renderer decides how a provided credential is referenced.
 * The application Domain only consumes the resulting client configuration.</p>
 */
enum KafkaCredentialManagement {
    /** The selected Kafka operator creates the credential material. */
    PLATFORM_GENERATED,

    /** Operations provides credential material through an external source. */
    OPERATOR_PROVIDED
}
