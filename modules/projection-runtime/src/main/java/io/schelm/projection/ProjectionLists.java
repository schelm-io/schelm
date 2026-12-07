// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

import groovy.lang.Closure;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Runtime construction used by generated list projections. */
public final class ProjectionLists {
    private ProjectionLists() {}

    public static <T> List<T> snapshot(List<T> selected) {
        return Collections.unmodifiableList(new ArrayList<>(selected));
    }

    public static <T> List<T> project(List<?> selected, String field, Class<?> donorType, Closure<T> factory) {
        if (selected == null) {
            throw new IllegalArgumentException(field + ": selected list is null");
        }
        List<T> result = new ArrayList<>(selected.size());
        for (Object donor : selected) {
            int index = result.size();
            if (donor == null) {
                throw new IllegalArgumentException(field + ": null donor at index " + index);
            }
            try {
                result.add(factory.call(donorType.cast(donor)));
            } catch (Exception failure) {
                throw new IllegalArgumentException(field + ": child construction failed at index " + index, failure);
            }
        }
        return Collections.unmodifiableList(result);
    }
}
