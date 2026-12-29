// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import io.schelm.api.Fact;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.Collectors;

/** Checks the Engine-owned part of Operations contract admission. */
public final class OperationsContracts {
    private static final String API_TYPES_RESOURCE = "/META-INF/schelm/engine-api-types";
    private static final Set<String> API_TYPES = apiTypes();

    private OperationsContracts() {}

    /** A public type from the original Engine API, whether the API is separate or shaded. */
    public static boolean isEngineApi(Class<?> type) {
        return type.getClassLoader() == Fact.class.getClassLoader()
                && Modifier.isPublic(type.getModifiers())
                && API_TYPES.contains(type.getName());
    }

    private static Set<String> apiTypes() {
        try (var source = Fact.class.getResourceAsStream(API_TYPES_RESOURCE)) {
            if (source == null) throw new IllegalStateException("Engine API type index is missing");
            return new String(source.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read the Engine API type index", failure);
        }
    }
}
