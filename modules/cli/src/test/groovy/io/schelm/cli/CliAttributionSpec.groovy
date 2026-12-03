// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.fasterxml.jackson.core.JsonFactory
import spock.lang.Specification

import java.util.jar.JarFile

class CliAttributionSpec extends Specification {
    def 'the executable retains both Jackson notices and the nested parser license verbatim'() {
        expect:
        new JarFile(System.getProperty('schelm.cli.jar')).withCloseable { executable ->
            checkOriginalEntries(executable, JsonFactory, 'jackson-core',
                    ['META-INF/LICENSE', 'META-INF/NOTICE', 'META-INF/FastDoubleParser-ThirdParty-LICENSE'])
            checkOriginalEntries(executable, Class.forName('com.fasterxml.jackson.databind.ObjectMapper'), 'jackson-databind',
                    ['META-INF/LICENSE', 'META-INF/NOTICE'])
        }
    }

    private static boolean checkOriginalEntries(JarFile executable, Class<?> type, String module, List<String> paths) {
        File source = new File(type.protectionDomain.codeSource.location.toURI())
        String version = source.name.substring(module.length() + 1, source.name.length() - '.jar'.length())
        String prefix = "META-INF/third-party/com.fasterxml.jackson.core/$module/$version/${source.name}/"
        new JarFile(source).withCloseable { original ->
            paths.each { path ->
                def retained = executable.getJarEntry(prefix + path)
                assert retained != null: prefix + path
                byte[] expected = original.getInputStream(original.getJarEntry(path)).withCloseable { it.bytes }
                byte[] actual = executable.getInputStream(retained).withCloseable { it.bytes }
                assert Arrays.equals(actual, expected): prefix + path
            }
        }
        true
    }
}
