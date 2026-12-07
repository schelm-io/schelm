#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
set -euo pipefail

probe=$(cd "$(dirname "$0")" && pwd)
engine=$(cd "$probe/../.." && pwd)
wrapper="$engine/gradlew"
published=false
if [[ "${1:-}" = --published ]]; then
    published=true
    repository=${2:?Give the absolute Maven repository with the finished Engine publications}
    [[ "$repository" = /* && -d "$repository" ]]
    shift 2
fi
results=${1:?Pass a new absolute evidence directory}
shift
[[ "$results" = /* && ! -e "$results" ]]
mkdir -p "$results"

if [[ "$published" = false ]]; then
    repository="$results/maven"
    set -- --offline "$@"
fi
gradle_args=(--console=plain "$@")

run() {
    /usr/bin/time -p "$wrapper" "${gradle_args[@]}" \
        "-Dmaven.repo.local=$repository" "$@"
}

if [[ "$published" = false ]]; then
    run -p "$engine" :schelm-projection-runtime:publishToMavenLocal \
        :schelm-projection-compiler:publishToMavenLocal :schelm-api:publishToMavenLocal \
        :schelm-runtime:publishToMavenLocal 2>&1 | tee "$results/publish.log"
fi
run -p "$probe/binary-child" clean publishToMavenLocal printCompilePath 2>&1 | tee "$results/child-publish.log"
run -p "$probe/consumer" clean sourcesJar verifyProjection verifyPlayground verifyBindingPlayground printClasspaths \
    2>&1 | tee "$results/consumer.log"
"${SCHELM_TARGETS_PYTHON:-python3}" "$probe/check-artifacts.py" "$repository" | tee "$results/artifacts.log"

reject() {
    local fixture=$1
    shift
    local log="$results/$fixture.log"
    if run -p "$probe/consumer" compileNegative "-PnegativeCase=$fixture" >"$log" 2>&1; then
        echo "Expected $fixture to fail compilation" >&2
        return 1
    fi
    for diagnostic in "$@"; do
        if ! grep -Eq "$diagnostic" "$log"; then
            cat "$log" >&2
            return 1
        fi
    done
    cat "$log"
}

reject MisspelledMember 'MisspelledMember.groovy: 11:.*No such property: nmae for class: example.Resolved'
reject WrongResult 'WrongResult.groovy: 11:.*Cannot assign value of type example.Database to variable of type java.lang.Integer'
reject GeneratedFinalWrite 'GeneratedFinalWrite.groovy: 9:.*read-only property: resolved' \
    'GeneratedFinalWrite.groovy: 10:.*read-only property: name' \
    'GeneratedFinalWrite.groovy: 14:.*read-only property: topics' \
    'GeneratedFinalWrite.groovy: 15:.*read-only property: borrowedTopics' \
    'GeneratedFinalWrite.groovy: 19:.*read-only property: topics' \
    'GeneratedFinalWrite.groovy: 20:.*read-only property: borrowedTopics' \
    'GeneratedFinalWrite.groovy: 24:.*read-only property: sorted' \
    'GeneratedFinalWrite.groovy: 25:.*read-only property: borrowedNavigable'
reject ExplicitFinalWrite 'ExplicitFinalWrite.groovy: 9:.*read-only property: resolved' \
    'ExplicitFinalWrite.groovy: 10:.*read-only property: name'
reject InternalFinalWrite 'InternalFinalWrite.groovy: 17:.*read-only property: resolved' 'InternalFinalWrite.groovy: 18:.*read-only property: name'

reject ImplicitCoercion 'ImplicitCoercion.groovy: 11:.*Projection selector type example.Database is not assignable to java.lang.String'
reject ClassCheckedCoercion 'ClassCheckedCoercion.groovy: 13:.*Projection selector type example.Database is not assignable to java.lang.String'
reject WrongChildDonor 'WrongChildDonor.groovy: 11:.*Cannot find matching constructor example.MessagingConfig\(example.Database\)'
reject CoercedChildDonor 'CoercedChildDonor.groovy: 20:.*Projection selector type groovy.lang.GString is not assignable to java.lang.String'
reject InvalidRole \
    'InvalidRole.groovy: 9:.*ClassNeedsAnnotationCheck.*only valid on classes annotated with Projection' \
    'InvalidRole.groovy: 15:.*ModifiersCheck.*must not have modifiers static' \
    'InvalidRole.groovy: 15:.*NotTogetherWithCheck.*Not allowed to use' \
    'InvalidRole.groovy: 16:.*ModifiersCheck.*must not have modifiers static'
reject SelectorParameter 'SelectorParameter.groovy: 11:.*Expected a selector closure with one expression and no parameters'

reject ListElementTypes \
    'ListElementTypes.groovy: 26:.*example.Database is not assignable to example.ResolvedTopic.*column 16' \
    'ListElementTypes.groovy: 27:.*groovy.lang.GString is not assignable to java.lang.String.*column 16'
reject ListTargetShapes \
    'ListTargetShapes.groovy: 16:.*target must be List<E> with a concrete element type' \
    'ListTargetShapes.groovy: 17:.*target must be List<E> with a concrete element type' \
    'ListTargetShapes.groovy: 18:.*target must be List<E> with a concrete element type' \
    'ListTargetShapes.groovy: 19:.*element requires a single public @ProjectionConstructor with donor parameters'
reject ListSourceShapes \
    'ListSourceShapes.groovy: 23:.*source must be List<E> with a concrete element type' \
    'ListSourceShapes.groovy: 24:.*source must be List<E> with a concrete element type' \
    'ListSourceShapes.groovy: 25:.*source must be List<E> with a concrete element type' \
    'ListSourceShapes.groovy: 26:.*source must be List<E> with a concrete element type'
reject ListSourceNotList \
    'ListSourceNotList.groovy: 16:.*Cannot find matching method.*ProjectionLists#project' \
    'ListSourceNotList.groovy: 17:.*Cannot find matching method.*ProjectionMaps#project'

reject MapEntryTypes \
    'MapEntryTypes.groovy: 27:.*Map projection key type groovy.lang.GString is not assignable to java.lang.String.*column 16' \
    'MapEntryTypes.groovy: 28:.*Map projection value type example.Database is not assignable to example.ResolvedTopic.*column 16' \
    'MapEntryTypes.groovy: 29:.*Map projection value type groovy.lang.GString is not assignable to java.lang.String.*column 16'
reject MapTargetShapes \
    'MapTargetShapes.groovy: 16:.*target must be Map<K,V> with concrete key and value types' \
    'MapTargetShapes.groovy: 17:.*target must be Map<K,V> with concrete key and value types' \
    'MapTargetShapes.groovy: 18:.*target must be Map<K,V> with concrete key and value types' \
    'MapTargetShapes.groovy: 19:.*target must be Map<K,V> with concrete key and value types' \
    'MapTargetShapes.groovy: 20:.*element requires a single public @ProjectionConstructor with donor parameters' \
    'MapTargetShapes.groovy: 21:.*target must be Map<K,V> with concrete key and value types' \
    'MapTargetShapes.groovy: 22:.*target must be Map<K,V> with concrete key and value types'
reject MapSourceShapes \
    'MapSourceShapes.groovy: 24:.*source must be Map<K,V> with concrete key and value types' \
    'MapSourceShapes.groovy: 25:.*source must be Map<K,V> with concrete key and value types' \
    'MapSourceShapes.groovy: 26:.*source must be Map<K,V> with concrete key and value types' \
    'MapSourceShapes.groovy: 27:.*source must be Map<K,V> with concrete key and value types' \
    'MapSourceShapes.groovy: 28:.*source must be Map<K,V> with concrete key and value types'

reject ForwardPaths 'ForwardPaths.groovy: 11:.*No such property: endpoit for class: example.DeliveryRoute'
reject ForwardReceiverType \
    'ForwardReceiverType.groovy: 15:.*Projection selector type groovy.lang.GString is not assignable to java.lang.String.*column 24'
reject ForwardCollisions \
    'ForwardCollisions.groovy: 12:.*Forwarded member conflicts with label' \
    'ForwardCollisions.groovy: 19:.*Forwarded member conflicts with getHost' \
    'ForwardCollisions.groovy: 26:.*Forwarded member conflicts with label' \
    'ForwardCollisions.groovy: 33:.*Forwarded member conflicts with renameLabel' \
    'ForwardCollisions.groovy: 40:.*Forwarded member conflicts with describe' \
    'ForwardCollisions.groovy: 46:.*Expected distinct forwarded names without bean setters'
reject ForwardApi \
    'ForwardApi.groovy: 9:.*Cannot set read-only property: label' \
    'ForwardApi.groovy: 10:.*Cannot find matching method example.WrappedDelivery#describe\(example.Database\)'

reject SetElementTypes \
    'SetElementTypes.groovy: 29:.*Set projection element type groovy.lang.GString is not assignable to java.lang.String.*column 16' \
    'SetElementTypes.groovy: 30:.*Set projection element type example.Database is not assignable to example.ResolvedTopic.*column 16' \
    'SetElementTypes.groovy: 31:.*Map projection key type groovy.lang.GString is not assignable to java.lang.String.*column 16' \
    'SetElementTypes.groovy: 32:.*Map projection value type example.Database is not assignable to example.ResolvedTopic.*column 16' \
    'SetElementTypes.groovy: 33:.*Set projection element type example.TestMode is not assignable to example.ResolvedTopic.*column 16'
reject SetTargetShapes \
    'SetTargetShapes.groovy: 16:.*target must be Set<E> with a concrete element type' \
    'SetTargetShapes.groovy: 17:.*target must be Set<E> with a concrete element type' \
    'SetTargetShapes.groovy: 18:.*target must be Set<E> with a concrete element type' \
    'SetTargetShapes.groovy: 19:.*target must be Set<E> with a concrete element type' \
    'SetTargetShapes.groovy: 20:.*target must be Set<E> with a concrete element type' \
    'SetTargetShapes.groovy: 21:.*Collection projection target must be List<E>, Set<E> or Map<K,V>' \
    'SetTargetShapes.groovy: 22:.*element requires a single public @ProjectionConstructor with donor parameters'
reject SetSourceShapes \
    'SetSourceShapes.groovy: 25:.*source must be Set<E> with a concrete element type' \
    'SetSourceShapes.groovy: 26:.*source must be Set<E> with a concrete element type' \
    'SetSourceShapes.groovy: 27:.*source must be Set<E> with a concrete element type' \
    'SetSourceShapes.groovy: 28:.*source must be Set<E> with a concrete element type' \
    'SetSourceShapes.groovy: 29:.*source must be Set<E> with a concrete element type' \
    'SetSourceShapes.groovy: 30:.*source must be Set<E> with a concrete element type'

reject BinaryMissingMarker \
    'BinaryMissingMarker.groovy: 14:.*Child projection requires a single public @ProjectionConstructor' \
    'BinaryMissingMarker.groovy: 15:.*List projection element requires a single public @ProjectionConstructor' \
    'BinaryMissingMarker.groovy: 16:.*Set projection element requires a single public @ProjectionConstructor' \
    'BinaryMissingMarker.groovy: 17:.*Map projection element requires a single public @ProjectionConstructor' \
    'BinaryMissingMarker.groovy: 18:.*Child projection requires a single public @ProjectionConstructor' \
    'BinaryMissingMarker.groovy: 19:.*Child projection requires a single public @ProjectionConstructor'
reject BinaryWrongScalar \
    'BinaryWrongScalar.groovy: 12:.*Cannot find matching constructor childmodel.PublishedTopic\(example.Database\)'
reject BinaryWrongElements \
    'BinaryWrongElements.groovy: 18:.*List projection element type example.Database is not assignable to childmodel.TopicDonor.*column 16' \
    'BinaryWrongElements.groovy: 19:.*Set projection element type example.Database is not assignable to childmodel.TopicDonor.*column 16' \
    'BinaryWrongElements.groovy: 20:.*Map projection value type example.Database is not assignable to childmodel.TopicDonor.*column 16'

reject ComputedTypes \
    'ComputedTypes.groovy: 13:.*Projection selector type java.time.Duration is not assignable to java.lang.String.*column 13' \
    'ComputedTypes.groovy: 14:.*Projection selector type java.math.BigInteger is not assignable to java.lang.String.*column 13' \
    'ComputedTypes.groovy: 15:.*Projection selector type groovy.lang.GString is not assignable to java.lang.String.*column 13'
reject ComputedMember 'ComputedMember.groovy: 11:.*Cannot find matching method example.ComputedInputs#renderLable'
reject ComputedScope \
    'ComputedScope.groovy: 12:.*Selector variable must name a declared donor: label' \
    'ComputedScope.groovy: 13:.*Selector method call requires an explicit receiver' \
    'ComputedScope.groovy: 14:.*Nested closures are outside the computed selector spike' \
    'ComputedScope.groovy: 15:.*Selector expression cannot assign or update a value directly' \
    'ComputedScope.groovy: 16:.*Selector must access donor values through properties or methods'

reject HookOwnership \
    'HookOwnership.groovy: 6:.*require exactly one @Initialize method' \
    'HookOwnership.groovy: 16:.*did not initialize @HookSlot untouched' \
    'HookOwnership.groovy: 23:.*reads @HookSlot later before initialization.*column 17' \
    'HookOwnership.groovy: 26:.*initializes @HookSlot delay more than once' \
    'HookOwnership.groovy: 27:.*may assign only @HookSlot fields: selected' \
    'HookOwnership.groovy: 28:.*may assign only @HookSlot fields: ordinary' \
    'HookOwnership.groovy: 29:.*may assign only @HookSlot fields: input' \
    'HookOwnership.groovy: 30:.*requires straight-line typed local declarations or direct @HookSlot assignments' \
    'HookOwnership.groovy: 40:.*@Initialize must be a private instance void method without parameters' \
    'HookOwnership.groovy: 43:.*require exactly one @Initialize method'
reject HookType 'HookType.groovy: 16:.*Projection selector type java.time.Duration is not assignable to java.lang.String.*column 17'
reject HookApi \
    'HookApi.groovy: 10:.*read-only property: initialDelay' \
    'HookApi.groovy: 11:.*read-only property: maxDelay' \
    'HookApi.groovy: 12:.*Cannot find matching method example.RetryProjection#initializeRetry'
reject HookRole 'HookRole.groovy: 9:.*NotTogetherWithCheck.*Not allowed to use'

reject DonorConstructorCalls \
    'DonorConstructorCalls.groovy: 10:.*Cannot find matching constructor example.MultiDonorConfig\(example.EnvironmentInput, example.ApplicationInput\)' \
    'DonorConstructorCalls.groovy: 11:.*Cannot find matching constructor example.MultiDonorConfig\(example.ApplicationInput, example.EnvironmentInput, childmodel.KafkaEndpoint\)' \
    'DonorConstructorCalls.groovy: 12:.*read-only property: environment'
reject NestedDonorBinding \
    'NestedDonorBinding.groovy: 9:.*requires at least one @Donor' \
    'NestedDonorBinding.groovy: 19:.*requires an explicit list of 2 donor arguments' \
    'NestedDonorBinding.groovy: 20:.*requires an explicit list of 3 donor arguments' \
    'NestedDonorBinding.groovy: 21:.*Collection projection with requires an explicit list of 2 shared donor arguments' \
    'NestedDonorBinding.groovy: 22:.*requires an explicit list of 3 donor arguments'
reject NestedDonorTypes \
    'NestedDonorTypes.groovy: 13:.*Cannot find matching constructor childmodel.PublishedRoute\(childmodel.KafkaEndpoint, childmodel.TopicDonor, childmodel.TopicDonor\)'
reject NestedDonorCoercion \
    'NestedDonorCoercion.groovy: 17:.*Projection selector type groovy.lang.GString is not assignable to java.lang.String.*column 17' \
    'NestedDonorCoercion.groovy: 18:.*Projection selector type groovy.lang.GString is not assignable to java.lang.String.*column 33'

reject DonorMetadataTarget 'DonorMetadataTarget.groovy: 17:.*Annotation @example.FieldOnly is not allowed on element PARAMETER'
reject DonorMetadataRetention 'DonorMetadataRetention.groovy: 17:.*Copied donor parameter metadata requires RUNTIME retention'

reject CollectionDonorShape \
    'CollectionDonorShape.groovy: 15:.*requires an explicit list of 2 shared donor arguments' \
    'CollectionDonorShape.groovy: 16:.*requires an explicit list of 2 shared donor arguments' \
    'CollectionDonorShape.groovy: 17:.*only supported for collection projection'
reject CollectionDonorTypes \
    'CollectionDonorTypes.groovy: 22:.*TopicDonor is not assignable to childmodel.KafkaEndpoint.*column 51' \
    'CollectionDonorTypes.groovy: 22:.*KafkaEndpoint is not assignable to childmodel.TopicDonor.*column 59' \
    'CollectionDonorTypes.groovy: 23:.*GString is not assignable to java.lang.String.*column 51' \
    'CollectionDonorTypes.groovy: 24:.*List projection element type example.Database is not assignable to childmodel.TopicDonor'

reject PlaygroundInlineMapping \
    'PlaygroundInlineMapping.groovy: 12:.*Nested closures.*column 35' \
    'PlaygroundInlineMapping.groovy: 13:.*Nested closures.*column 38' \
    'PlaygroundInlineMapping.groovy: 14:.*Nested closures.*column 35'
reject PlaygroundWrongMapping \
    'PlaygroundWrongMapping.groovy: 11:.*Cannot assign java.util.List<java.lang.String> to: java.util.List<java.lang.Integer>' \
    'PlaygroundWrongMapping.groovy: 12:.*Cannot assign java.util.List<java.lang.String> to: java.util.List<java.lang.Integer>'
reject PlaygroundProjectHelper \
    'PlaygroundProjectHelper.groovy: 11:.*List projection element requires a single public @ProjectionConstructor'
reject PlaygroundScalarCoercion \
    'PlaygroundScalarCoercion.groovy: 11:.*java.lang.Integer is not assignable to java.lang.String.*column 13'
reject PlaygroundMissingMapper \
    'PlaygroundMissingMapper.groovy: 11:.*Cannot find matching method playground.Topic#getNmae'

missing_compiler="$results/missing-compiler.log"
if run -p "$probe/consumer" compileWithoutCompiler >"$missing_compiler" 2>&1; then
    echo 'Expected projection authoring without the compiler to fail' >&2
    exit 1
fi
grep -E 'Could not find class for Transformation Processor .*io.schelm.projection.compiler.ProjectionTransform' "$missing_compiler" \
    || { cat "$missing_compiler" >&2; exit 1; }
