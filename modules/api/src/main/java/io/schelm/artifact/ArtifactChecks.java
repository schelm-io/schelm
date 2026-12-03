// SPDX-License-Identifier: Apache-2.0
package io.schelm.artifact;

import io.schelm.renderexec.ContributionLedger.Origin;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Read-only checking seam; neither rendering nor package/target loading is required. */
public final class ArtifactChecks {
    private ArtifactChecks() {}
    public enum Status { VIOLATION, UNCHECKABLE }
    public record Location(int artifactPosition, String path, Integer documentPosition, List<Origin> origins) {
        public Location { origins = List.copyOf(origins); }
        public static Location artifact(ArtifactSnapshot snapshot, int index) {
            Artifact artifact = snapshot.artifacts().get(index);
            return new Location(index, artifact.path(), null, artifact.origins());
        }
    }
    public record Finding(Status status, String code, String message, List<Location> locations, Throwable cause) {
        public Finding {
            Objects.requireNonNull(status); Objects.requireNonNull(code); Objects.requireNonNull(message);
            locations = List.copyOf(locations);
        }
    }
    @FunctionalInterface public interface Check<C> {
        List<Finding> check(ArtifactSnapshot snapshot, C inputs);
    }
    public record Request<C>(Check<C> checker, C inputs) {
        public Request { Objects.requireNonNull(checker); }
        private List<Finding> run(ArtifactSnapshot snapshot) { return checker.check(snapshot, inputs); }
    }
    public record Report(List<Finding> findings) {
        public Report { findings = List.copyOf(findings); }
        public boolean passed() { return findings.isEmpty(); }
        public void requireValid() { if (!passed()) throw new CheckFailure(this); }
    }
    public static final class CheckFailure extends IllegalArgumentException {
        private final Report report;
        public CheckFailure(Report report) {
            super(report.findings().getFirst().code() + ": " + report.findings().getFirst().message(),
                    report.findings().getFirst().cause());
            this.report = report;
        }
        public Report report() { return report; }
    }
    /** Generic destination check always runs; adapter exceptions propagate, never imply success. */
    public static Report check(ArtifactSnapshot snapshot, List<Request<?>> requests) {
        var findings = new ArrayList<>(destinations(snapshot));
        for (Request<?> request : List.copyOf(requests)) findings.addAll(request.run(snapshot));
        return new Report(findings);
    }
    public static List<Finding> destinations(ArtifactSnapshot snapshot) {
        var findings = new ArrayList<Finding>();
        var artifacts = snapshot.artifacts();
        var keys = artifacts.stream().map(artifact -> artifact.path().toLowerCase(Locale.ROOT)).toList();
        // A pairwise scan also detects file-versus-parent-directory conflicts.
        for (int i = 0; i < artifacts.size(); i++) {
            String left = keys.get(i);
            for (int j = i + 1; j < artifacts.size(); j++) {
                String right = keys.get(j);
                if (left.equals(right) || left.startsWith(right + "/") || right.startsWith(left + "/"))
                    findings.add(new Finding(Status.VIOLATION, "DESTINATION_CONFLICT",
                            "Conflicting destinations: " + artifacts.get(i).path() + " and " + artifacts.get(j).path(),
                            List.of(Location.artifact(snapshot, i), Location.artifact(snapshot, j)), null));
            }
        }
        return List.copyOf(findings);
    }
}
