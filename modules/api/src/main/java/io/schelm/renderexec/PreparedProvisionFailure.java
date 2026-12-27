// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderexec;

import java.util.Objects;

/** Controlled facts about an invalid initial provision, independent of the provided object's contents. */
public final class PreparedProvisionFailure extends IllegalArgumentException {
    public enum Reason {
        INVALID_KEY("expected a qualified key and a reference contract"),
        NULL_VALUE("provided value is null"),
        INCOMPATIBLE_VALUE("provided value does not implement its contract"),
        DUPLICATE_KEY("duplicate prepared provider"),
        CONFLICTING_DECLARATIONS("conflicting @Provides declarations for the same getter"),
        INVALID_METHOD("@Provides requires a public instance method with no arguments and a reference return type"),
        INCOMPATIBLE_RETURN("@Provides return type is not assignable to its declared contract"),
        WRONG_CLASS_IDENTITY("contract does not have the selected Package's Class identity"),
        MIXED_DECLARATIONS("AppOp must choose either @Provides methods or AppOpProvider"),
        MISSING_VIEW("joint preparer returned no view"),
        MISSING_EXPORT_LIST("AppOpProvider returned no export list"),
        MISSING_EXPORT("export list contains a null entry"),
        MISSING_RELATIONSHIP("provision must declare a relationship");

        private final String description;
        Reason(String description) { this.description = description; }
        public String description() { return description; }
    }

    public record Declaration(String key, String contract, String relationship) {
        public static Declaration of(RunKey<?> key, String relationship) {
            String name = key == null ? null : key.name();
            Class<?> type = key == null ? null : key.type();
            return new Declaration(RunKey.isQualifiedName(name) ? name : null,
                    type == null ? null : type.getName(), relationship);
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
