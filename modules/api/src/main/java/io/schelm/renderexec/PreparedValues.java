// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import java.util.ArrayList;
import io.schelm.binding.BindingIndex;
import java.util.List;
import java.util.Objects;

import static io.schelm.renderexec.PreparedProvisionFailure.Reason.*;

/** Checked initial Shared Values for one invocation. Values retain their original identities. */
public record PreparedValues(String packageId, String preparer, List<Value> values) {
    public record Value(RunKey<?> key, Object value, String relationship) {
        public Value {
            if (relationship == null) throw new PreparedProvisionFailure(MISSING_RELATIONSHIP,
                    PreparedProvisionFailure.Declaration.of(key, null), null);
        }

        public static <T> Value of(RunKey<T> key, T value, String relationship) {
            return new Value(key, value, relationship);
        }
    }

    public PreparedValues {
        Objects.requireNonNull(packageId, "package id");
        Objects.requireNonNull(preparer, "preparer");
        if (values == null)
            throw new PreparedProvisionFailure(MISSING_EXPORT_LIST, null, null).inPreparation(packageId, preparer);
        values = new ArrayList<>(values);
        var addresses = new BindingIndex<PreparedProvisionFailure.Declaration>(BindingIndex.Scope.RENDER);
        for (var value : values) {
            if (value == null)
                throw new PreparedProvisionFailure(MISSING_EXPORT, null, null).inPreparation(packageId, preparer);
            var key = value.key();
            var declaration = PreparedProvisionFailure.Declaration.of(key, value.relationship());
            if (RunKey.problem(key) != null)
                throw new PreparedProvisionFailure(INVALID_KEY, declaration, null).inPreparation(packageId, preparer);
            if (value.value() == null)
                throw new PreparedProvisionFailure(NULL_VALUE, declaration, null).inPreparation(packageId, preparer);
            if (!key.type().isInstance(value.value()))
                throw new PreparedProvisionFailure(INCOMPATIBLE_VALUE, declaration, null).inPreparation(packageId, preparer);
            var previous = addresses.putIfAbsent(key, declaration);
            if (previous != null)
                throw new PreparedProvisionFailure(DUPLICATE_KEY, declaration, previous).inPreparation(packageId, preparer);
        }
        values = List.copyOf(values);
    }
}
