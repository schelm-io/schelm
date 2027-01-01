// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import java.util.Objects;

/** Controlled facts about an invalid initial provision, independent of the provided object's contents. */
public final class PreparedProvisionFailure extends IllegalArgumentException {
    public enum Reason {
        INVALID_KEY("expected a qualified key and a reference contract"),
        CONFLICTING_KEY_SOURCES("@Provides value and from are mutually exclusive"),
        INVALID_SELECTOR("expected one accessible JavaBean selector on the declared owner"),
        INVALID_SELECTOR_TYPE("selector must declare String or a resolved Collection<String>"),
        INVALID_SELECTOR_VALUE("selector returned an invalid key or empty key collection"),
        DUPLICATE_SELECTOR_KEY("selector returned a duplicate key"),
        UNREADABLE_SELECTOR("selector getter failed"),
        UNREADABLE_PROVISION("provision getter failed"),
        DYNAMIC_SCRIPT_PROVISION("Script projection provisions require a static key"),
        NULL_VALUE("provided value is null"),
        INCOMPATIBLE_VALUE("provided value does not implement its contract"),
        DUPLICATE_KEY("duplicate prepared provider"),
        CONFLICTING_DECLARATIONS("conflicting @Provides declarations for the same getter"),
        INVALID_METHOD("@Provides requires a public instance method with no arguments and a reference return type"),
        INCOMPATIBLE_RETURN("@Provides return type is not assignable to its declared contract"),
        WRONG_CLASS_IDENTITY("contract does not have the selected Package's Class identity"),
        MIXED_DECLARATIONS("Prepared View must choose either @Provides methods or PreparedValueProvider"),
        MISSING_VIEW("joint preparer returned no view"),
        MISSING_EXPORT_LIST("PreparedValueProvider returned no export list"),
        MISSING_EXPORT("export list contains a null entry"),
        MISSING_RELATIONSHIP("provision must declare a relationship");

        private final String description;
        Reason(String description) { this.description = description; }
        public String description() { return description; }
    }

    public record Declaration(String key, String contract, String relationship) {
        public Declaration {
            key = bounded(key);
            contract = bounded(contract);
            relationship = bounded(relationship);
        }

        public static Declaration of(RunKey<?> key, String relationship) {
            Class<?> type = key == null ? null : key.type();
            return new Declaration(key == null || RunKey.problem(key) != null ? null : key.name(),
                    type == null ? null : type.getName(), relationship);
        }

        private static String bounded(String text) {
            if (text == null) return null;
            int length = Math.min(512, text.codePointCount(0, text.length()));
            return text.substring(0, text.offsetByCodePoints(0, length));
        }

        private static String display(String value) {
            return value == null ? "null" : value.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]", "?");
        }

        @Override
        public String toString() {
            return "Declaration[key=" + display(key) + ", contract=" + display(contract)
                    + ", relationship=" + display(relationship) + "]";
        }
    }

    private final Reason reason;
    private final Declaration declaration;
    private final Declaration conflicting;
    private final String packageId;
    private final String preparer;

    public PreparedProvisionFailure(Reason reason, Declaration declaration, Declaration conflicting) {
        this(reason, declaration, conflicting, null, null, null);
    }

    public PreparedProvisionFailure(Reason reason, Declaration declaration, Declaration conflicting, Throwable cause) {
        this(reason, declaration, conflicting, null, null, cause);
    }

    private PreparedProvisionFailure(Reason reason, Declaration declaration, Declaration conflicting,
                                     String packageId, String preparer, Throwable cause) {
        super(reason.description() + "; declaration=" + declaration
                + (conflicting == null ? "" : "; conflicting declaration=" + conflicting)
                + (packageId == null ? "" : "; Package=" + packageId + "; preparer=" + preparer), cause);
        this.reason = reason;
        this.declaration = declaration;
        this.conflicting = conflicting;
        this.packageId = packageId;
        this.preparer = preparer;
    }

    public PreparedProvisionFailure inPreparation(String packageId, String preparer) {
        if (Objects.equals(this.packageId, packageId) && Objects.equals(this.preparer, preparer)) return this;
        return new PreparedProvisionFailure(reason, declaration, conflicting, packageId, preparer, this);
    }

    public Reason reason() { return reason; }
    public Declaration declaration() { return declaration; }
    public Declaration conflicting() { return conflicting; }
    public String packageId() { return packageId; }
    public String preparer() { return preparer; }
}
