// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

/** Controlled source roles; arbitrary Model/provider failures remain available as the cause. */
public final class ModelRenderFailure extends RuntimeException {
    public enum Stage { PACKAGE_LOADING, DATA_INPUTS, BASE_ENVIRONMENTS, ENVIRONMENT_OVERRIDES, ENVIRONMENT_SELECTION, APPLICATION_MODEL, APP_OP_PREPARATION, RENDERING }
    private final Stage stage;
    public record ValidationDiagnostic(String location, String advice) {}
    private final java.util.List<ValidationDiagnostic> validationDiagnostics;
    private final java.util.List<String> availableEnvironments;
    ModelRenderFailure(Stage stage, java.util.List<ValidationDiagnostic> validationDiagnostics,
                       java.util.List<String> availableEnvironments, Throwable cause) {
        super("Failure during " + stage, cause);
        this.stage = stage;
        this.validationDiagnostics = java.util.List.copyOf(validationDiagnostics);
        this.availableEnvironments = java.util.List.copyOf(availableEnvironments);
    }
    public java.util.List<ValidationDiagnostic> validationDiagnostics() { return validationDiagnostics; }
    public java.util.List<String> availableEnvironments() { return availableEnvironments; }
    public Stage stage() { return stage; }
}
