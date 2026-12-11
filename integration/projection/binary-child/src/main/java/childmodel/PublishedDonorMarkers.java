// SPDX-License-Identifier: Apache-2.0
package childmodel;

import io.schelm.projection.CopyToDonorParameter;
import io.schelm.projection.Donor;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

public final class PublishedDonorMarkers {
    private PublishedDonorMarkers() {}

    @Donor
    @Target(ElementType.ANNOTATION_TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface DonorRole {}

    @DonorRole
    @CopyToDonorParameter
    @Target({ElementType.FIELD, ElementType.PARAMETER})
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Input {
        Class<?> contract();
        String[] tags();
        String owner() default "consumer";
    }

    @Target({ElementType.FIELD, ElementType.PARAMETER})
    @Retention(RetentionPolicy.RUNTIME)
    public @interface FieldLabel {}
}
