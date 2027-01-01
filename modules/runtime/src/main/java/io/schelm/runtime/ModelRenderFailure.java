// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

/** Controlled source roles; arbitrary Model/provider failures remain available as the cause. */
public final class ModelRenderFailure extends RuntimeException {
    public enum Stage { PACKAGE_LOADING, DATA_INPUTS, ENVIRONMENT_MODEL, FACT_ASSIGNMENTS, FACT_INVENTORY, APPLICATION_MODEL, APP_OP_PREPARATION, RENDERING }
    private final Stage stage;
    public record ValidationDiagnostic(String location, String advice) {}
    private final java.util.List<ValidationDiagnostic> validationDiagnostics;
    ModelRenderFailure(Stage stage, java.util.List<ValidationDiagnostic> validationDiagnostics,
                       Throwable cause) {
        super("Failure during " + stage, cause);
        this.stage = stage;
        this.validationDiagnostics = java.util.List.copyOf(validationDiagnostics);
    }
    /** Application Model decoding before Package and Schema admission. */
    public static ModelRenderFailure applicationModel(Throwable cause) {
        return new ModelRenderFailure(Stage.APPLICATION_MODEL, java.util.List.of(), cause);
    }
    public java.util.List<ValidationDiagnostic> validationDiagnostics() { return validationDiagnostics; }
    public Stage stage() { return stage; }
}
