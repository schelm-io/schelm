// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL

/**
 * Logical HTTP endpoint exposed by an application.
 * Routing, host names, Services, and Ingress resources are resolved later.
 */
@DSL
abstract class HttpEndpoint extends Domain {
    /** Container-facing application port before network projection. */
    Integer port
}

/** Public HTTP API endpoint used by the reference application. */
@DSL
class PublicApi extends HttpEndpoint {}
