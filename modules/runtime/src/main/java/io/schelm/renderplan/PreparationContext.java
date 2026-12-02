// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderplan;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.schelm.renderplan.RenderPlanException.Phase.PREPARATION;

/** Synchronous, thread-confined dependency capture during prepare, including renderer-declared transitive inputs. */
public final class PreparationContext {
    private final RenderPlan.Entry entry;
    private final RenderPlanner.Snapshots snapshots;
    private final Map<SourceIdentity, InputSnapshot> dependencies = new LinkedHashMap<>();
    private boolean open = true;

    PreparationContext(RenderPlan.Entry entry, RenderPlanner.Snapshots snapshots) {
        this.entry = entry;
        this.snapshots = snapshots;
    }

    public InputSnapshot capture(String rootRelativePath) {
        if (!open) throw new RenderPlanException(PREPARATION, entry + ": dependency capture is closed");
        try {
            InputSnapshot input = snapshots.capture(entry.source().root(), rootRelativePath);
            dependencies.putIfAbsent(input.source(), input);
            return input;
        } catch (Exception failure) {
            throw new RenderPlanException(PREPARATION, "renderer '" + entry.rendererId() + "', " + entry.source()
                + ": cannot capture dependency '" + rootRelativePath + "'", failure);
        }
    }

    List<InputSnapshot> close() {
        open = false;
        return List.copyOf(dependencies.values());
    }
}
