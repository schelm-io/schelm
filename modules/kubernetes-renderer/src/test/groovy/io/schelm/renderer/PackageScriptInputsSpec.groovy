// SPDX-License-Identifier: Apache-2.0
package io.schelm.renderer

import io.schelm.renderscript.TargetCatalog
import spock.lang.Specification
import spock.lang.TempDir
import java.nio.file.*
import java.util.jar.*

class PackageScriptInputsSpec extends Specification {
    @TempDir Path temporary

    def 'explicit outer entries execute authoritative text in place without discovering extra Scripts'() {
        given:
        Path scripts = Files.createDirectory(temporary.resolve('render'))
        Files.writeString(scripts.resolve('10-main.render.groovy'), 'seen.add(View.value())')
        Files.writeString(scripts.resolve('View.groovy'), "class View { static value() { 'outer-text' } }")
        Files.writeString(scripts.resolve('99-unselected.render.groovy'), "throw new AssertionError('unlisted Script executed')")
        def context = context(scripts, ['10-main.render.groovy'], ['View.groovy'])
        def seen = []

        when:
        def selected = PackageScriptInputs.open(context)
        PackageScripts.execute(context, new TargetCatalog([]), [seen: seen])

        then:
        selected.directory() == scripts.toRealPath()
        selected.rootId() == 'package:file:///product.zip#reviewed-digest'
        seen == ['outer-text']
        Files.readString(scripts.resolve('10-main.render.groovy')) == 'seen.add(View.value())'
    }

    def 'declared paths admit nested folders and file name suffixes'() {
        given:
        Path root = Files.createDirectory(temporary.resolve('render'))
        String name = 'group-1/nested_2/10.workload.render.groovy'
        Path source = root.resolve(name)
        Files.createDirectories(source.parent)
        Files.writeString(source, '')

        expect:
        PackageScriptInputs.open(context(root, [name], [])).entries() == [name]
    }

    def 'missing authoritative text fails even when the renderer JAR contains a hidden fallback'() {
        given:
        Path scripts = Files.createDirectory(temporary.resolve('render'))
        Path jar = temporary.resolve('renderer.jar')
        new JarOutputStream(Files.newOutputStream(jar)).withCloseable { out ->
            out.putNextEntry(new JarEntry('META-INF/schelm/render/10-main.render.groovy'))
            out.write("throw new AssertionError('hidden fallback executed')".bytes)
            out.closeEntry()
        }
        def context = new PackageRenderContext(jar, null, scripts, ['10-main.render.groovy'], [],
            'file:///product.zip#digest', null, null, getClass().classLoader)

        when:
        PackageScriptInputs.open(context)

        then:
        thrown(NoSuchFileException)
    }

    def 'invalid or repeated outer selections fail explicitly'() {
        given:
        Path scripts = Files.createDirectory(temporary.resolve('render'))

        when:
        PackageScriptInputs.open(context(scripts, entries, helpers))

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(message)

        where:
        entries                                            | helpers                    | message
        []                                                 | []                         | 'nonempty'
        ['../escape.render.groovy']                        | []                         | 'Invalid declared'
        ['10-main.render.groovy', '10-main.render.groovy']   | []                         | 'Duplicate'
        ['10-main.render.groovy']                           | ['10-main.render.groovy']  | 'distinct'
    }

    def 'checkout override provenance uses its actual source root and rejects escaping links'() {
        given:
        Path scripts = Files.createDirectory(temporary.resolve('render'))
        Path override = Files.createDirectory(temporary.resolve('override'))
        Path outside = temporary.resolve('outside.render.groovy')
        Files.writeString(outside, 'outside')
        Files.writeString(override.resolve('10-main.render.groovy'), "throw new IllegalStateException('override-marker')")
        def context = new PackageRenderContext(temporary.resolve('renderer.jar'), null, scripts,
            ['10-main.render.groovy'], [], 'file:///product.zip#digest', override, null, getClass().classLoader)

        when:
        PackageScripts.execute(context, new TargetCatalog([]), [:])

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message.contains(override.toAbsolutePath().toString())
        failureChain(failure.cause).any { it.message?.contains('checkout-override:' + override.toRealPath().toUri()) }
        failureChain(failure.cause).any { it.message?.contains('override-marker') }
        !failure.message.contains('override-marker')
        !failure.message.contains('schelm-render-input-')

        when:
        Files.delete(override.resolve('10-main.render.groovy'))
        Files.createSymbolicLink(override.resolve('10-main.render.groovy'), outside)
        PackageScriptInputs.open(context)

        then:
        def escape = thrown(IllegalArgumentException)
        escape.message.contains('escapes input directory')
    }

    private PackageRenderContext context(Path scripts, List<String> entries, List<String> helpers) {
        new PackageRenderContext(temporary.resolve('renderer.jar'), null, scripts, entries, helpers,
            'file:///product.zip#reviewed-digest', null, 'ops-namespace', getClass().classLoader)
    }
    private static List<Throwable> failureChain(Throwable failure) {
        def failures = []
        for (Throwable current = failure; current != null && failures.size() < 12; current = current.cause) failures << current
        failures
    }

}
