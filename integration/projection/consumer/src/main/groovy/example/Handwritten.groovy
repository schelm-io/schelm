// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.CompileStatic

@CompileStatic
class Handwritten {
    final Resolved resolved
    final String name
    final Database database
    final HandwrittenMessaging messaging
    String localNote

    private Handwritten(Resolved resolved, String name, Database database, HandwrittenMessaging messaging) {
        this.resolved = resolved
        this.name = name
        this.database = database
        this.messaging = messaging
    }

    static Handwritten from(Resolved resolved) {
        new Handwritten(resolved, resolved.name, resolved.database, new HandwrittenMessaging(resolved.topics))
    }
}

@CompileStatic
class HandwrittenMessaging {
    private final Topics topics
    final String prefix

    HandwrittenMessaging(Topics topics) {
        this.topics = topics
        this.prefix = topics.prefix
    }
}
