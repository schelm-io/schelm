// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.DSL
import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct

/**
 * A semantic part of an application contract that can contribute to several
 * downstream consumers, such as deployment resources, runtime configuration,
 * documentation, or integration-test projections.
 *
 * <p>A Domain is not a Kubernetes resource and does not imply whether the
 * application provides or consumes the modeled capability.</p>
 */
@DSL
abstract class Domain {}

/**
 * Intrinsic application configuration that does not belong to a technical
 * integration Domain such as messaging, persistence, or networking.
 */
@DSL
abstract class ApplicationDomain extends Domain {}

/**
 * Semantic workload requirements supplied by an application schema.
 * Concrete CPU, memory, placement, and JVM options are resolved through an
 * Environment and remain outside this source model.
 */
@DSL
abstract class Workload extends Domain {
    /** Logical sizing class interpreted by the selected Environment. */
    ResourceClass resourceClass

    /** Requested number of workload replicas before deployment resolution. */
    @Required
    Integer replicas
}

/** A JVM-based application workload without resolved JVM command-line flags. */
@DSL
class JvmWorkload extends Workload {}

/**
 * Root contract for one application schema.
 * Concrete subclasses declare specifically named Domain fields while generic
 * consumers use {@link DomainProvider#getAllDomains(Class)} to query those same instances.
 */
@DSL
abstract class Application extends DomainProvider {
    /** Supplier-visible application or image version used by the reference model. */
    @Required
    @Struct.Required
    String version

}
