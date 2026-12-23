// SPDX-License-Identifier: Apache-2.0
package example

import childmodel.PublishedDonorMarkers
import childmodel.PublishedDonorView
import childmodel.TopicDonor
import groovy.transform.TypeChecked
import io.schelm.projection.Canvas
import io.schelm.projection.CanvasConstructor
import io.schelm.projection.Donor
import io.schelm.projection.From
import io.schelm.projection.Project

import java.lang.annotation.ElementType
import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy
import java.lang.annotation.Target
import java.lang.reflect.ParameterizedType

class ComposedDonorProbe {
    @TypeChecked
    static void verify() {
        def topic = new TopicDonor(physicalName: 'events')
        List<TopicDonor> topics = [topic]
        def view = new ComposedDonorView(topic, topics)

        assert view.topic.is(topic) && view.topics.is(topics)
        assert view.physicalName == 'events'
        assert view.local.topic.is(topic)
        assert view.children*.topic == [topic]
        assert view.published.topic.is(topic)

        def constructor = ComposedDonorView.getConstructor(TopicDonor, List)
        assert ComposedDonorView.declaredConstructors.length == 1
        assert constructor.isAnnotationPresent(CanvasConstructor)
        assert constructor.parameterTypes[0].is(TopicDonor)
        assert constructor.parameterTypes[1].is(List)
        def topicsType = (ParameterizedType) constructor.genericParameterTypes[1]
        assert topicsType.actualTypeArguments[0].is(TopicDonor)
        def topicParameter = constructor.parameters[0]
        def marker = topicParameter.getAnnotation(PublishedDonorMarkers.Input)
        assert marker.annotationType().is(PublishedDonorMarkers.Input)
        assert marker.contract().is(TopicDonor)
        assert marker.tags().toList() == ['primary', 'audit']
        assert marker.owner() == 'consumer'
        assert topicParameter.declaredAnnotations.length == 1
        assert constructor.parameters[1].declaredAnnotations.length == 0
        assert ComposedDonorView.getDeclaredField('topic').isAnnotationPresent(PublishedDonorMarkers.FieldLabel)
        def published = PublishedDonorView.getConstructor(TopicDonor)
        assert published.isAnnotationPresent(CanvasConstructor)
        assert published.parameters[0].getAnnotation(PublishedDonorMarkers.Input).tags().toList() == ['published']
        try {
            new PublishedDonorView(null)
            throw new AssertionError('expected the published constructor to reject a null donor')
        } catch (IllegalArgumentException failure) {
            assert failure.message == "Canvas childmodel.PublishedDonorView requires non-null donor 'topic'"
        }
        assert new OrdinaryMarkerUser().task() == 'work'
    }
}

@Canvas(from = { topic })
class ComposedDonorView {
    @PublishedDonorMarkers.Input(contract = TopicDonor, tags = ['primary', 'audit'])
    @PublishedDonorMarkers.FieldLabel
    TopicDonor topic

    @InputDiamond
    List<TopicDonor> topics

    String physicalName
    @From({ topic }) @Project LocalDonorView local
    @From({ topic }) @Project PublishedDonorView published
    @From({ topics }) @Project List<LocalDonorView> children
}

@Canvas
class LocalDonorView {
    @InputDiamond @UnrelatedCycleA TopicDonor topic
}

@Donor
@Target(ElementType.ANNOTATION_TYPE)
@Retention(RetentionPolicy.RUNTIME)
@interface InputRoot {}

@InputRoot
@Target(ElementType.ANNOTATION_TYPE)
@interface LeftInput {}

@InputRoot
@Target(ElementType.ANNOTATION_TYPE)
@interface RightInput {}

@LeftInput @RightInput
@Target([ElementType.FIELD, ElementType.LOCAL_VARIABLE])
@Retention(RetentionPolicy.SOURCE)
@interface InputDiamond {}

@UnrelatedCycleB
@interface UnrelatedCycleA {}

@UnrelatedCycleA
@interface UnrelatedCycleB {}

class OrdinaryMarkerUser {
    @InputDiamond String field = 'work'

    String task() {
        @InputDiamond String local = field
        local
    }
}
