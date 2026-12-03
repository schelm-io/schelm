// SPDX-License-Identifier: Apache-2.0
package io.schelm.artifact;

import io.schelm.renderexec.ContributionContent;
import io.schelm.renderexec.ContributionLedger;
import io.schelm.renderexec.ContributionLedger.Origin;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Explicit host-supplied addressing. No implicit same-path concatenation or file writes. */
public final class ArtifactFinalizer {
    @FunctionalInterface public interface BundleFormat {
        BundledContent bundle(List<ContributionContent> members);
    }
    /** One range per member in supplied member order. */
    public record Range(int start, int end) {}
    public record BundledContent(String mediaType, String content, List<Range> ranges) {
        public BundledContent { Objects.requireNonNull(content); ranges = List.copyOf(ranges); }
    }
    public record Assignment(String path, List<Integer> members, BundleFormat bundleFormat) {
        public Assignment {
            Objects.requireNonNull(path); members = List.copyOf(members);
            if (members.isEmpty() || (bundleFormat == null && members.size() != 1))
                throw new IllegalArgumentException("Standalone requires one member; a bundle requires at least one");
        }
        public static Assignment single(int contribution, String path) {
            return new Assignment(path, List.of(contribution), null);
        }
        public static Assignment bundle(String path, List<Integer> members, BundleFormat format) {
            return new Assignment(path, members, Objects.requireNonNull(format));
        }
    }
    public static final class FinalizationFailure extends IllegalArgumentException {
        private final List<Origin> origins;
        public FinalizationFailure(String message, List<Origin> origins, Throwable cause) {
            super(message, cause); this.origins = List.copyOf(origins);
        }
        public List<Origin> origins() { return origins; }
    }
    /** Artifact order is assignment order; bundle order is explicit member order. */
    public ArtifactSnapshot finish(ContributionLedger ledger, List<Assignment> assignments) {
        assignments = List.copyOf(assignments);
        var contributions = ledger.contributions();
        boolean[] assigned = new boolean[contributions.size()];
        for (Assignment assignment : assignments) {
            for (int index : assignment.members()) {
                if (index < 0 || index >= assigned.length)
                    throw new FinalizationFailure("Unknown contribution position: " + index, List.of(), null);
                if (assigned[index]) throw new FinalizationFailure("Repeated contribution assignment: " + index,
                        List.of(contributions.get(index).origin()), null);
                assigned[index] = true;
            }
        }
        var missing = new ArrayList<Origin>();
        for (int i = 0; i < assigned.length; i++) if (!assigned[i]) missing.add(contributions.get(i).origin());
        if (!missing.isEmpty()) throw new FinalizationFailure("Missing contribution assignments", missing, null);
        var artifacts = new ArrayList<Artifact>();
        for (Assignment assignment : assignments) {
            var members = assignment.members().stream().map(contributions::get).toList();
            var origins = members.stream().map(ContributionLedger.Contribution::origin).toList();
            try {
                if (assignment.bundleFormat() == null) {
                    var content = members.getFirst().output();
                    artifacts.add(new Artifact(assignment.path(), content.mediaType(), content.content(), origins));
                } else {
                    var content = assignment.bundleFormat().bundle(members.stream()
                            .map(ContributionLedger.Contribution::output).toList());
                    if (content.ranges().size() != members.size())
                        throw new IllegalArgumentException("Bundler must return one content range per member");
                    var spans = new ArrayList<Artifact.OriginSpan>();
                    int previousEnd = 0;
                    for (int i = 0; i < members.size(); i++) {
                        Range range = content.ranges().get(i);
                        if (range.start() < previousEnd) throw new IllegalArgumentException("Overlapping bundle ranges");
                        spans.add(new Artifact.OriginSpan(range.start(), range.end(), List.of(origins.get(i))));
                        previousEnd = range.end();
                    }
                    artifacts.add(new Artifact(assignment.path(), content.mediaType(), content.content(), origins, spans));
                }
            } catch (RuntimeException exception) {
                throw new FinalizationFailure("Cannot finalize " + assignment.path(),
                        origins, exception);
            }
        }
        var snapshot = new ArtifactSnapshot(artifacts, ledger.transformations());
        ArtifactChecks.check(snapshot, List.of()).requireValid();
        return snapshot;
    }
}
