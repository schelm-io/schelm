// SPDX-License-Identifier: Apache-2.0
package childmodel;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

public final class RetentionControl {
    @Retention(RetentionPolicy.CLASS)
    @Target({ElementType.FIELD, ElementType.CONSTRUCTOR})
    public @interface ClassRetained {}

    @Retention(RetentionPolicy.RUNTIME)
    @Target({ElementType.FIELD, ElementType.CONSTRUCTOR})
    public @interface RuntimeRetained {}

    @ClassRetained
    @RuntimeRetained
    public RetentionControl(String donor) {}
}
