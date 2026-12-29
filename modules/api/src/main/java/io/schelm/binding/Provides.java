// SPDX-License-Identifier: Apache-2.0
package io.schelm.binding;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Publishes a completed original under an exact contract and one or more keys. */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.LOCAL_VARIABLE})
@Repeatable(Provides.List.class)
public @interface Provides {
    /** Explicit publication key. Omit to use the type default or a selector. */
    String value() default BindingNames.DEFAULT_NAME;

    /** JavaBean property on the Fact itself or the owner of the provision getter. */
    String from() default BindingNames.NO_SELECTOR;

    /** Advertised contract. Omit to use the declared provision type. */
    Class<?> type() default Void.class;

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface List {
        Provides[] value();
    }
}
