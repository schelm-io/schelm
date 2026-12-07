// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import groovy.lang.Closure;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Runtime construction used by generated map value projections. */
public final class ProjectionMaps {
    private ProjectionMaps() {}

    public static <K, T> Map<K, T> project(Map<?, ?> selected, String field, Class<K> keyType,
                                           Class<?> donorType, Closure<T> factory) {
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
            T child;
            try {
                child = factory.call(donorType.cast(donor));
            } catch (Exception failure) {
                throw new IllegalArgumentException(field + ": child construction failed at entry " + index, failure);
            }
            if (result.putIfAbsent(checkedKey, child) != null) {
                throw new IllegalArgumentException(field + ": key collision at entry " + index);
            }
        }
        return Collections.unmodifiableMap(result);
    }
}
