// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

/** The journey tests launch the same Java toolchain as their Gradle test worker. */
final class JourneyJava {
    static List<String> command() {
        String executable = System.getProperty('schelm.cli.java')
        String vm = System.getProperty('java.vm.name')
        boolean supported = vm in ['OpenJDK 64-Bit Server VM', 'Java HotSpot(TM) 64-Bit Server VM']
        if (supported && !Boolean.getBoolean('schelm.cli.test.stockJvm')) {
            return [executable, '-XX:TieredStopAtLevel=1']
        }
        [executable]
    }

    private JourneyJava() {}
}
