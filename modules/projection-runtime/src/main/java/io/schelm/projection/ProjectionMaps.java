// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import groovy.lang.Closure;
import groovy.transform.stc.ClosureParams;
import groovy.transform.stc.FirstParam;

import java.util.AbstractMap;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiFunction;

/** Runtime construction used by generated map value projections. */
public final class ProjectionMaps {
    private ProjectionMaps() {}

    public static <K, V, R> Map<K, R> mapValues(Map<? extends K, V> selected, String field, Class<K> keyType,
            @ClosureParams(FirstParam.SecondGenericType.class) Closure<R> mapper) {
        return transform(selected, field, keyType, false, (key, value) -> mapper.call(value));
    }

    public static <K, V, R> Map<K, R> mapKeyValue(Map<? extends K, V> selected, String field, Class<K> keyType,
                                                 Closure<R> mapper) {
        return transform(selected, field, keyType, false, (key, value) -> mapper.call(key, value));
    }

    public static <K, V, R> Map<K, R> mapEntries(Map<? extends K, V> selected, String field, Class<K> keyType,
                                                Closure<R> mapper) {
        return transform(selected, field, keyType, false,
                (key, value) -> mapper.call(new AbstractMap.SimpleImmutableEntry<>(key, value)));
    }

    public static <K, T> Map<K, T> project(Map<?, ?> selected, String field, Class<K> keyType,
                                           Class<?> donorType, Closure<T> factory) {
        return transform(selected, field, keyType, true, (key, value) -> factory.call(donorType.cast(value)));
    }

    private static <K, T> Map<K, T> transform(Map<?, ?> selected, String field, Class<K> keyType,
                                              boolean constructingChild, BiFunction<K, Object, T> factory) {
        if (selected == null) {
            throw new IllegalArgumentException(field + ": selected map is null");
        }
        Map<K, T> result = new LinkedHashMap<>();
        for (var entry : selected.entrySet()) {
            int index = result.size();
            Object key = entry.getKey();
            if (key == null) {
                throw new IllegalArgumentException(field + ": null key at entry " + index);
            }
            Object donor = entry.getValue();
            if (donor == null) {
                throw new IllegalArgumentException(field + ": null donor at entry " + index);
            }

            K checkedKey;
            try {
                checkedKey = keyType.cast(key);
            } catch (ClassCastException failure) {
                throw new IllegalArgumentException(field + ": key type mismatch at entry " + index, failure);
            }
            T value;
            if (constructingChild) {
                try {
                    value = factory.apply(checkedKey, donor);
                } catch (Exception failure) {
                    throw new IllegalArgumentException(field + ": child construction failed at entry " + index, failure);
                }
            } else {
                value = factory.apply(checkedKey, donor);
            }
            if (result.containsKey(checkedKey)) {
                throw new IllegalArgumentException(field + ": key collision at entry " + index);
            }
            result.put(checkedKey, value);
        }
        return Collections.unmodifiableMap(result);
    }
}
