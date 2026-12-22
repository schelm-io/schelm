// SPDX-License-Identifier: Apache-2.0
package io.schelm.targets;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Intrinsic resource identity, explicit scope and original-schema provenance, owned by this target library. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface TargetResource {
    String apiVersion();
    String kind();
    /** SHA-256 of the entire pinned original schema file. */
    String schemaSha256();
    /** Required explicit authority from the target library; never inferred from a rendered resource. */
    Scope scope();

    enum Scope { NAMESPACED, CLUSTER }
}
