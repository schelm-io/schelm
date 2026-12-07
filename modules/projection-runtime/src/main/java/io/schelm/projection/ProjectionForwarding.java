// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection;

/** Runtime null and failure context for the generated forwarders. */
public final class ProjectionForwarding {
    private ProjectionForwarding() {}

    public static <T> T requireReceiver(T receiver, String step) {
        if (receiver == null) throw new IllegalStateException(step + " is null");
        return receiver;
    }

    public static IllegalStateException failed(String member, Exception cause) {
        return new IllegalStateException("Forwarding " + member + " failed", cause);
    }
}
