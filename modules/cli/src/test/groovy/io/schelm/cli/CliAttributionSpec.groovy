// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.blackbuild.annodocimal.annotations.AnnoDoc
import com.fasterxml.jackson.core.JsonFactory
import spock.lang.Specification

import java.util.jar.JarFile

class CliAttributionSpec extends Specification {
    def 'the executable retains the Jackson notices and nested third-party licenses verbatim'() {
        expect:
        new JarFile(System.getProperty('schelm.cli.jar')).withCloseable { executable ->
            checkOriginalEntries(executable, JsonFactory, 'com.fasterxml.jackson.core', 'jackson-core',
                    ['META-INF/LICENSE', 'META-INF/NOTICE', 'META-INF/FastDoubleParser-ThirdParty-LICENSE'])
            checkOriginalEntries(executable, Class.forName('com.fasterxml.jackson.databind.ObjectMapper'), 'com.fasterxml.jackson.core', 'jackson-databind',
                    ['META-INF/LICENSE', 'META-INF/NOTICE'])
            checkOriginalEntries(executable, AnnoDoc, 'com.blackbuild.annodocimal', 'anno-docimal-annotations',
                    ['META-INF/anno-docimal/LICENSE'])
            checkOriginalEntries(executable, Class.forName('com.blackbuild.annodocimal.ast.Documentation'),
                    'com.blackbuild.annodocimal', 'anno-docimal-ast', ['META-INF/anno-docimal/LICENSE'])
        }
    }

    private static boolean checkOriginalEntries(JarFile executable, Class<?> type, String group, String module, List<String> paths) {
        File source = new File(type.protectionDomain.codeSource.location.toURI())
        String version = source.name.substring(module.length() + 1, source.name.length() - '.jar'.length())
        String prefix = "META-INF/third-party/$group/$module/$version/${source.name}/"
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
