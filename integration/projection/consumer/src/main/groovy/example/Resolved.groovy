// SPDX-License-Identifier: Apache-2.0
package example

import groovy.transform.TupleConstructor

@TupleConstructor
class Resolved {
    String name
    Database database
    Topics topics
}

class Database {
    String host
}

class Topics {
    String prefix
}
