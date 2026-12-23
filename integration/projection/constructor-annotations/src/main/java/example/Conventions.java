// SPDX-License-Identifier: Apache-2.0
package example;

import io.schelm.projection.ConstructorAnnotations;
import io.schelm.projection.CopyToDonorParameter;
import jakarta.inject.Inject;
import jakarta.inject.Qualifier;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.ANNOTATION_TYPE;
import static java.lang.annotation.ElementType.CONSTRUCTOR;
import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.CLASS;
import static java.lang.annotation.RetentionPolicy.RUNTIME;
import static java.lang.annotation.RetentionPolicy.SOURCE;

public final class Conventions {
    private Conventions() {}

    @ConstructorAnnotations({Inject.class, ClassMarker.class, SourceMarker.class})
    @Retention(RUNTIME)
    @Target(ANNOTATION_TYPE)
    public @interface InjectableConstructor {}

    @InjectableConstructor
    @Retention(RUNTIME)
    @Target(TYPE)
    public @interface InjectableLedger {}

    @Retention(CLASS)
    @Target(CONSTRUCTOR)
    public @interface ClassMarker {
        String category() default "ledger";
    }

    @Retention(SOURCE)
    @Target(CONSTRUCTOR)
    public @interface SourceMarker {}

    @CopyToDonorParameter
    @Qualifier
    @Retention(RUNTIME)
    @Target({FIELD, PARAMETER})
    public @interface PrimaryRegion {}

    public record Service(String name) {}

    public record Region(String code) {}
}
