// SPDX-License-Identifier: Apache-2.0
package example.supplier;

import io.schelm.renderexec.RunKey;

public record SharedMessage(String text) {
    public static final RunKey<SharedMessage> MESSAGE = new RunKey<>("example-supplier/message", SharedMessage.class);
}
