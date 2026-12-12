// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.PublishedTopic
import childmodel.RetentionControl
import childmodel.TopicDonor
import childmodel.UnmarkedTopic
import io.schelm.projection.Donor
import io.schelm.projection.CanvasConstructor
import org.codehaus.groovy.ast.ClassHelper
import org.codehaus.groovy.ast.decompiled.DecompiledClassNode
import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.Phases

import java.lang.reflect.Constructor
import java.lang.reflect.Modifier

class BinaryChildProbe {
    static void verify() {
        def first = new TopicDonor(physicalName: 'first')
        def second = new TopicDonor(physicalName: 'second')
        def inputs = new PublishedInputs(
                topic: first,
                topicList: [second, first, second],
                topicSet: new LinkedHashSet([second, first]),
                topicMap: [a: first, b: second, c: first])
        def parent = new BinaryParent(inputs)
        assert parent.source.is(inputs)

        assert parent.single.topic.is(first)
        assert parent.single.name == 'first'
        assert parent.list*.name == ['second', 'first', 'second']
        assert parent.list[0].topic.is(second) && parent.list[1].topic.is(first) && parent.list[2].topic.is(second)
        assert !parent.list[0].is(parent.list[2])
        assert parent.set*.name == ['second', 'first']
        assert parent.set.toList()[0].topic.is(second) && parent.set.toList()[1].topic.is(first)
        assert parent.map.keySet().toList() == ['a', 'b', 'c']
        assert parent.map.a.topic.is(first) && parent.map.b.topic.is(second) && parent.map.c.topic.is(first)
        assert !parent.map.a.is(parent.map.c)

        def definingJar = PublishedTopic.protectionDomain.codeSource.location
        assert new File(definingJar.toURI()).name == 'projection-test-child-0.1.0-SNAPSHOT.jar'
        assert TopicDonor.protectionDomain.codeSource.location == definingJar
        assert BinaryParent.protectionDomain.codeSource.location != definingJar
        ([parent.single] + parent.list + parent.set.toList() + parent.map.values()).each { child ->
            assert child.class.is(PublishedTopic)
            assert child.topic.class.is(TopicDonor)
            assert child.class.protectionDomain.codeSource.location == definingJar
        }
        ['getList', 'getSet', 'getMap'].each { name ->
            def arguments = BinaryParent.getMethod(name).genericReturnType.actualTypeArguments
            assert arguments[-1].is(PublishedTopic)
        }

        assert parent.single.label == 'first:child'
        assert Modifier.isFinal(PublishedTopic.getDeclaredField('label').modifiers)
        assert !PublishedTopic.methods*.name.contains('setLabel')
        assert !PublishedTopic.declaredMethods*.name.contains('contributeLabel')
        assert parent.single.note == 'binary'
        parent.single.note = 'edited'
        assert parent.single.note == 'edited'

        def donorConstructor = PublishedTopic.getConstructor(TopicDonor)
        assert PublishedTopic.declaredConstructors.size() == 1
        assert Modifier.isPublic(donorConstructor.modifiers)
        assert donorConstructor.parameterTypes[0].is(TopicDonor)
        assert new UnmarkedTopic(first).topic.is(first)

        verifyMetadataVisibility(donorConstructor)
    }

    private static void verifyMetadataVisibility(Constructor<?> donorConstructor) {
        def loader = new GroovyClassLoader(BinaryChildProbe.class.classLoader)
        try {
            def unit = new CompilationUnit(new CompilerConfiguration(), null, loader)
            unit.addSource('MetadataView.groovy', '''
                import childmodel.PublishedTopic
                import childmodel.RetentionControl

                class MetadataView {
                    PublishedTopic child
                    RetentionControl retention
                }
            ''')
            unit.compile(Phases.SEMANTIC_ANALYSIS)
            def view = unit.ast.getClass('MetadataView')
            def binary = view.getDeclaredField('child').type.redirect()
            assert binary instanceof DecompiledClassNode
            assert binary.getDeclaredField('topic').annotations*.classNode*.name.toSet() ==
                    [Donor.name, RetentionControl.ClassRetained.name, RetentionControl.RuntimeRetained.name].toSet()
            ['name', 'label', 'note'].each { name ->
                assert binary.getDeclaredField(name).annotations.empty
            }
            def constructor = binary.declaredConstructors.getFirst()
            assert constructor.annotations*.classNode*.name.contains(CanvasConstructor.name)
            assert constructor.parameters*.type*.name == [TopicDonor.name]
            assert constructor.parameters[0].annotations.empty
            def control = view.getDeclaredField('retention').type.redirect().declaredConstructors.getFirst()
            assert control.annotations*.classNode*.name.containsAll(
                    [RetentionControl.ClassRetained.name, RetentionControl.RuntimeRetained.name])

            def reflected = ClassHelper.make(PublishedTopic)
            assert reflected.getDeclaredField('topic').annotations*.classNode*.name.toSet() ==
                    [Donor.name, RetentionControl.RuntimeRetained.name].toSet()
            assert PublishedTopic.getDeclaredField('topic').isAnnotationPresent(Donor)
            assert donorConstructor.parameters[0].declaredAnnotations.length == 0
            assert reflected.declaredConstructors.getFirst().annotations*.classNode*.name.contains(CanvasConstructor.name)
            assert donorConstructor.isAnnotationPresent(CanvasConstructor)
        } finally {
            loader.close()
        }
    }
}
