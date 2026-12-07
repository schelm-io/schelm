// SPDX-License-Identifier: Apache-2.0
package playground

import example.LiveEndpoint
import io.schelm.projection.*

@Canvas(from = { topic })
class LocalCanvasMisuse {
    @Donor TopicSettings topic
    @Local @From({ topic.name }) String capture
    @Local @Project({ it.toString() }) String projection
    @Local @Wrap(members = ['host']) private LiveEndpoint endpoint
    @Local @Donor ClusterContext context
    @Local @HookSlot String hook
}
