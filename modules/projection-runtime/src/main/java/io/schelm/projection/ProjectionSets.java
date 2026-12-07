// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import groovy.lang.Closure;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Runtime construction used by generated set projections. */
public final class ProjectionSets {
    private ProjectionSets() {}

    public static <T> Set<T> project(Set<?> selected, String field, Class<?> donorType, Closure<T> factory) {
        if (selected == null) {
            throw new IllegalArgumentException(field + ": selected set is null");
        }
        Set<T> result = new LinkedHashSet<>();
        for (Object donor : selected) {
            int index = result.size();
            if (donor == null) {
                throw new IllegalArgumentException(field + ": null donor at index " + index);
            }
            T child;
            try {
                child = factory.call(donorType.cast(donor));
            } catch (Exception failure) {
                throw new IllegalArgumentException(field + ": child construction failed at index " + index, failure);
            }
            if (!result.add(child)) {
                throw new IllegalArgumentException(field + ": equal projected element at index " + index);
            }
        }
        return Collections.unmodifiableSet(result);
    }
}
