// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli;

import java.util.List;

/** Selection context for a failed release render, retaining the original phase and check evidence. */
final class ReleaseRenderFailure extends RuntimeException {
    final String release;
    final String stage;
    final String member;
    final List<ReleaseArtifacts.Source> sources;

    ReleaseRenderFailure(CheckoutRelease selection, String member, List<ReleaseArtifacts.Source> sources, Throwable cause) {
        super("Release rendering failed", cause);
        release = selection.registration().id();
        stage = selection.stage().getName();
        this.member = member;
        this.sources = List.copyOf(sources);
    }

    ReleaseArtifacts.Source sourceAt(int position) {
        return position >= 0 && position < sources.size() ? sources.get(position) : null;
    }
}
