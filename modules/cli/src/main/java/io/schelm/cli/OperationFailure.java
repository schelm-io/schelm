// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

/** Owned operation phase context; exit classification belongs to the CLI process boundary. Messages contain only fixed advice. */
public final class OperationFailure extends RuntimeException {
    public enum Stage {
        PROMOTION("Cannot promote Package; check the finished source/BOM, RC-to-Final transition and unused output path"),
        DESCRIPTOR("Cannot select GitOps inputs; check schelm-repo.yaml and the registered target and stage"),
        RESOLUTION("Cannot resolve Package products; check descriptor selections and repository access"),
        LOCK("Cannot verify the selected lock and Package products; run resolve and review the lock"),
        AUTHORING_SCHEMA("Cannot verify the selected Application's managed root version; check the original schema, root ownership and KlumAST RC.2 input metadata"),
        MODEL_SOURCES("Cannot select Model sources; check the Operations stage and this deployment's application and Fact assignment paths"),
        RENDER_INPUTS("Cannot select render inputs; check render.inputs and Package roles"),
        RELEASE_AGGREGATION("Cannot assemble or check the finished release artifacts"),
        OUTPUT_PREPARATION("Cannot prepare output; check destination, staging and backup directories"),
        OUTPUT_PROTECTION("Output directory must not replace the checkout, Operations inputs or neighboring deployment paths through publication"),
        OUTPUT("Cannot form or publish complete output; inspect destination, staging and backup directories");
        final String advice;
        Stage(String advice) { this.advice = advice; }
    }
    private final Stage stage;
    public OperationFailure(Stage stage, Throwable cause) { super(stage.advice, cause); this.stage = stage; }
    public Stage stage() { return stage; }
}
