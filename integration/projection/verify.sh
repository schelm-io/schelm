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
    ORG_GRADLE_PROJECT_schelmEngineVersion=$(run -p "$engine" \
        ${SCHELM_ENGINE_REFERENCE_BRANCH:+"-PreferenceBranch=$SCHELM_ENGINE_REFERENCE_BRANCH"} -q :printVersion)
    export ORG_GRADLE_PROJECT_schelmEngineVersion
    run -p "$engine" ${SCHELM_ENGINE_REFERENCE_BRANCH:+"-PreferenceBranch=$SCHELM_ENGINE_REFERENCE_BRANCH"} \
        :schelm-projection-runtime:publishToMavenLocal \
        :schelm-projection-compiler:publishToMavenLocal :schelm-api:publishToMavenLocal \
        :schelm-target-support:publishToMavenLocal :schelm-runtime:publishToMavenLocal 2>&1 | tee "$results/publish.log"
fi
run -p "$probe/constructor-annotations" clean check 2>&1 | tee "$results/constructor-annotations.log"
test ! -e "$probe/constructor-annotations/build/idea/schelm-canvas-gdsl/schelm-canvas.gdsl"
run -p "$probe/constructor-annotations" -PcanvasGdsl=true runGroovyCaller 2>&1 | tee "$results/constructor-gdsl.log"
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
reject WrongChildDonor 'WrongChildDonor.groovy: 12:.*Cannot find matching constructor example.MessagingConfig\(example.Database\)'
reject CoercedChildDonor 'CoercedChildDonor.groovy: 21:.*Projection selector type groovy.lang.GString is not assignable to java.lang.String'
reject InvalidRole \
    'InvalidRole.groovy: 9:.*ClassNeedsAnnotationCheck.*only valid on classes annotated with Canvas' \
    'InvalidRole.groovy: 15:.*ModifiersCheck.*must not have modifiers static' \
    'InvalidRole.groovy: 15:.*NotTogetherWithCheck.*Not allowed to use' \
    'InvalidRole.groovy: 16:.*ModifiersCheck.*must not have modifiers static'
reject SelectorParameter 'SelectorParameter.groovy: 11:.*Expected a selector closure with one expression and no parameters'

reject ListElementTypes \
    'ListElementTypes.groovy: 27:.*example.Database is not assignable to example.ResolvedTopic.*column 13' \
    'ListElementTypes.groovy: 28:.*groovy.lang.GString is not assignable to java.lang.String.*column 13'
reject ListTargetShapes \
    'ListTargetShapes.groovy: 17:.*target must be List<E> with a concrete element type' \
    'ListTargetShapes.groovy: 18:.*target must be List<E> with a concrete element type' \
    'ListTargetShapes.groovy: 19:.*target must be List<E> with a concrete element type' \
    'ListTargetShapes.groovy: 20:.*element requires a single public @CanvasConstructor with donor parameters'
reject ListSourceShapes \
    'ListSourceShapes.groovy: 24:.*source must be List<E> with a concrete element type' \
    'ListSourceShapes.groovy: 25:.*source must be List<E> with a concrete element type' \
    'ListSourceShapes.groovy: 26:.*source must be List<E> with a concrete element type' \
    'ListSourceShapes.groovy: 27:.*source must be List<E> with a concrete element type'
reject ListSourceNotList \
    'ListSourceNotList.groovy: 17:.*Cannot find matching method.*ProjectionLists#project' \
    'ListSourceNotList.groovy: 18:.*Cannot find matching method.*ProjectionMaps#project'

reject MapEntryTypes \
    'MapEntryTypes.groovy: 28:.*Map projection key type groovy.lang.GString is not assignable to java.lang.String.*column 13' \
    'MapEntryTypes.groovy: 29:.*Map projection value type example.Database is not assignable to example.ResolvedTopic.*column 13' \
    'MapEntryTypes.groovy: 30:.*Map projection value type groovy.lang.GString is not assignable to java.lang.String.*column 13'
reject MapTargetShapes \
    'MapTargetShapes.groovy: 17:.*target must be Map<K,V> with concrete key and value types' \
    'MapTargetShapes.groovy: 18:.*target must be Map<K,V> with concrete key and value types' \
    'MapTargetShapes.groovy: 19:.*target must be Map<K,V> with concrete key and value types' \
    'MapTargetShapes.groovy: 20:.*target must be Map<K,V> with concrete key and value types' \
    'MapTargetShapes.groovy: 21:.*element requires a single public @CanvasConstructor with donor parameters' \
    'MapTargetShapes.groovy: 22:.*target must be Map<K,V> with concrete key and value types' \
    'MapTargetShapes.groovy: 23:.*target must be Map<K,V> with concrete key and value types'
reject MapSourceShapes \
    'MapSourceShapes.groovy: 25:.*source must be Map<K,V> with concrete key and value types' \
    'MapSourceShapes.groovy: 26:.*source must be Map<K,V> with concrete key and value types' \
    'MapSourceShapes.groovy: 27:.*source must be Map<K,V> with concrete key and value types' \
    'MapSourceShapes.groovy: 28:.*source must be Map<K,V> with concrete key and value types' \
    'MapSourceShapes.groovy: 29:.*source must be Map<K,V> with concrete key and value types'

reject ForwardPaths 'ForwardPaths.groovy: 12:.*No such property: endpoit for class: example.DeliveryRoute'
reject ForwardReceiverType \
    'ForwardReceiverType.groovy: 16:.*Projection selector type groovy.lang.GString is not assignable to java.lang.String.*column 13'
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
    'SetElementTypes.groovy: 30:.*Set projection element type groovy.lang.GString is not assignable to java.lang.String.*column 13' \
    'SetElementTypes.groovy: 31:.*Set projection element type example.Database is not assignable to example.ResolvedTopic.*column 13' \
    'SetElementTypes.groovy: 32:.*Map projection key type groovy.lang.GString is not assignable to java.lang.String.*column 13' \
    'SetElementTypes.groovy: 33:.*Map projection value type example.Database is not assignable to example.ResolvedTopic.*column 13' \
    'SetElementTypes.groovy: 34:.*Set projection element type example.TestMode is not assignable to example.ResolvedTopic.*column 13'
reject SetTargetShapes \
    'SetTargetShapes.groovy: 17:.*target must be Set<E> with a concrete element type' \
    'SetTargetShapes.groovy: 18:.*target must be Set<E> with a concrete element type' \
    'SetTargetShapes.groovy: 19:.*target must be Set<E> with a concrete element type' \
    'SetTargetShapes.groovy: 20:.*target must be Set<E> with a concrete element type' \
    'SetTargetShapes.groovy: 21:.*target must be Set<E> with a concrete element type' \
    'SetTargetShapes.groovy: 22:.*Collection projection target must be List<E>, Set<E> or Map<K,V>' \
    'SetTargetShapes.groovy: 23:.*element requires a single public @CanvasConstructor with donor parameters'
reject SetSourceShapes \
    'SetSourceShapes.groovy: 26:.*source must be Set<E> with a concrete element type' \
    'SetSourceShapes.groovy: 27:.*source must be Set<E> with a concrete element type' \
    'SetSourceShapes.groovy: 28:.*source must be Set<E> with a concrete element type' \
    'SetSourceShapes.groovy: 29:.*source must be Set<E> with a concrete element type' \
    'SetSourceShapes.groovy: 30:.*source must be Set<E> with a concrete element type' \
    'SetSourceShapes.groovy: 31:.*source must be Set<E> with a concrete element type'

reject BinaryMissingMarker \
    'BinaryMissingMarker.groovy: 15:.*Child projection requires a single public @CanvasConstructor' \
    'BinaryMissingMarker.groovy: 16:.*List projection element requires a single public @CanvasConstructor' \
    'BinaryMissingMarker.groovy: 17:.*Set projection element requires a single public @CanvasConstructor' \
    'BinaryMissingMarker.groovy: 18:.*Map projection element requires a single public @CanvasConstructor' \
    'BinaryMissingMarker.groovy: 19:.*Child projection requires a single public @CanvasConstructor' \
    'BinaryMissingMarker.groovy: 20:.*Child projection requires a single public @CanvasConstructor'
reject BinaryWrongScalar \
    'BinaryWrongScalar.groovy: 13:.*Cannot find matching constructor childmodel.PublishedTopic\(example.Database\)'
reject BinaryWrongElements \
    'BinaryWrongElements.groovy: 19:.*List projection element type example.Database is not assignable to childmodel.TopicDonor.*column 13' \
    'BinaryWrongElements.groovy: 20:.*Set projection element type example.Database is not assignable to childmodel.TopicDonor.*column 13' \
    'BinaryWrongElements.groovy: 21:.*Map projection value type example.Database is not assignable to childmodel.TopicDonor.*column 13'

reject ComputedTypes \
    'ComputedTypes.groovy: 13:.*Projection selector type java.time.Duration is not assignable to java.lang.String.*column 13' \
    'ComputedTypes.groovy: 14:.*Projection selector type java.math.BigInteger is not assignable to java.lang.String.*column 13' \
    'ComputedTypes.groovy: 15:.*Projection selector type groovy.lang.GString is not assignable to java.lang.String.*column 13'
reject ComputedMember 'ComputedMember.groovy: 11:.*Cannot find matching method example.ComputedInputs#renderLable'
reject ComputedScope \
    'ComputedScope.groovy: 12:.*Selector variable must name a declared donor: label' \
    'ComputedScope.groovy: 13:.*Selector method call requires an explicit receiver' \
    'ComputedScope.groovy: 14:.*Selector closure must read projection inputs through declared donors' \
    'ComputedScope.groovy: 15:.*Selector expression cannot assign or update a value directly' \
    'ComputedScope.groovy: 16:.*Selector must access donor values through properties or methods'

reject ContributionOwnership \
    'ContributionOwnership.groovy: 6:.*require exactly one @Contribute method' \
    'ContributionOwnership.groovy: 16:.*did not initialize CONTRIBUTED field untouched' \
    'ContributionOwnership.groovy: 23:.*reads CONTRIBUTED field later before initialization.*column 17' \
    'ContributionOwnership.groovy: 26:.*initializes CONTRIBUTED field delay more than once' \
    'ContributionOwnership.groovy: 27:.*may assign only CONTRIBUTED fields: selected' \
    'ContributionOwnership.groovy: 28:.*may assign only CONTRIBUTED fields: ordinary' \
    'ContributionOwnership.groovy: 29:.*may assign only CONTRIBUTED fields: input' \
    'ContributionOwnership.groovy: 30:.*requires straight-line typed local declarations or direct CONTRIBUTED assignments' \
    'ContributionOwnership.groovy: 40:.*@Contribute must be a private instance void method without parameters' \
    'ContributionOwnership.groovy: 43:.*require exactly one @Contribute method'
reject ContributionType 'ContributionType.groovy: 16:.*Projection selector type java.time.Duration is not assignable to java.lang.String.*column 17'
reject ContributionApi \
    'ContributionApi.groovy: 10:.*read-only property: initialDelay' \
    'ContributionApi.groovy: 11:.*read-only property: maxDelay' \
    'ContributionApi.groovy: 12:.*Cannot find matching method example.RetryProjection#contributeRetry'
reject ContributionRole 'ContributionRole.groovy: 9:.*CONTRIBUTED cannot be combined with From, Project or Wrap'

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
    'NestedDonorCoercion.groovy: 17:.*Projection selector type groovy.lang.GString is not assignable to java.lang.String.*column 14' \
    'NestedDonorCoercion.groovy: 18:.*Projection selector type groovy.lang.GString is not assignable to java.lang.String.*column 30'

reject DirectDonorOutsideCanvas 'DirectDonorOutsideCanvas.groovy: 7:.*@Donor fields require a @Canvas class'
reject DirectDonorSyntax \
    "DirectDonorSyntax.groovy: 9:.*'unknown'.*(not part of|not allowed)" \
    'DirectDonorSyntax.groovy: 10:.*Cannot specify duplicate annotation on the same member.*io\.schelm\.projection\.Donor'
reject ComposedDonorRoles \
    'ComposedDonorRoles.groovy: 12:.*A Canvas donor cannot be combined' \
    'ComposedDonorRoles.groovy: 13:.*A Canvas donor cannot be combined' \
    'ComposedDonorRoles.groovy: 14:.*A Canvas donor cannot be combined' \
    'ComposedDonorRoles.groovy: 15:.*A Canvas donor cannot be combined' \
    'ComposedDonorRoles.groovy: 16:.*A Canvas donor requires an instance field'
reject ComposedDonorCycle 'ComposedDonorCycle.groovy: 15:.*Cyclic Canvas donor composition: example.CycleA -> example.CycleB -> example.CycleA'

reject DonorMetadataTarget 'DonorMetadataTarget.groovy: 17:.*Annotation @example.FieldOnly is not allowed on element PARAMETER'
reject DonorMetadataRetention 'DonorMetadataRetention.groovy: 17:.*Copied donor parameter metadata requires RUNTIME retention'

reject CollectionDonorShape \
    'CollectionDonorShape.groovy: 15:.*requires an explicit list of 2 shared donor arguments' \
    'CollectionDonorShape.groovy: 16:.*requires an explicit list of 2 shared donor arguments' \
    'CollectionDonorShape.groovy: 17:.*only supported for collection projection'
reject CollectionDonorTypes \
    'CollectionDonorTypes.groovy: 22:.*TopicDonor is not assignable to childmodel.KafkaEndpoint.*column 49' \
    'CollectionDonorTypes.groovy: 22:.*KafkaEndpoint is not assignable to childmodel.TopicDonor.*column 57' \
    'CollectionDonorTypes.groovy: 23:.*GString is not assignable to java.lang.String.*column 49' \
    'CollectionDonorTypes.groovy: 24:.*List projection element type example.Database is not assignable to childmodel.TopicDonor'

reject PlaygroundWrongMapping \
    'PlaygroundWrongMapping.groovy: 11:.*Cannot assign java.util.List<java.lang.String> to: java.util.List<java.lang.Integer>' \
    'PlaygroundWrongMapping.groovy: 12:.*Cannot assign java.util.List<java.lang.String> to: java.util.List<java.lang.Integer>'
reject PlaygroundProjectHelper \
    'PlaygroundProjectHelper.groovy: 12:.*List projection element requires a single public @CanvasConstructor'
reject PlaygroundScalarCoercion \
    'PlaygroundScalarCoercion.groovy: 11:.*java.lang.Integer is not assignable to java.lang.String.*column 13'
reject PlaygroundMissingMapper \
    'PlaygroundMissingMapper.groovy: 11:.*Cannot find matching method playground.Topic#getNmae'

reject DefaultCanvasMisuse 'DefaultCanvasMisuse.groovy: 11:.*No such property: clusterName for class: playground.TopicSettings'
reject DefaultDonorMisuse 'DefaultDonorMisuse.groovy: 7:.*Canvas from requires a declared donor reference'
reject FieldRoleMisuse \
    'FieldRoleMisuse.groovy: 11:.*UNMANAGED cannot be combined with From, Project or Wrap' \
    'FieldRoleMisuse.groovy: 12:.*UNMANAGED cannot be combined with From, Project or Wrap' \
    'FieldRoleMisuse.groovy: 13:.*UNMANAGED cannot be combined with From, Project or Wrap' \
    'FieldRoleMisuse.groovy: 14:.*CONTRIBUTED cannot be combined with From, Project or Wrap' \
    'FieldRoleMisuse.groovy: 15:.*CONTRIBUTED cannot be combined with From, Project or Wrap' \
    'FieldRoleMisuse.groovy: 16:.*CONTRIBUTED requires an instance field' \
    'FieldRoleMisuse.groovy: 22:.*DERIVED requires a From selector or Canvas default donor' \
    'FieldRoleMisuse.groovy: 23:.*DERIVED requires a From selector or Canvas default donor'
reject DonorRoleMisuse \
    'DonorRoleMisuse.groovy: 9:.*NotTogetherWithCheck' \
    'DonorRoleMisuse.groovy: 10:.*NotTogetherWithCheck' \
    'DonorRoleMisuse.groovy: 11:.*NotTogetherWithCheck'
reject CanvasInheritance 'CanvasInheritance.groovy: 7:.*Canvas inheritance is not supported'
reject TypedOperationMisuse \
    'TypedOperationMisuse.groovy: 9:.*Ambiguous Project parameter' \
    'TypedOperationMisuse.groovy: 10:.*Ambiguous Project parameter' \
    'TypedOperationMisuse.groovy: 11:.*requires one parameter' \
    'TypedOperationMisuse.groovy: 12:.*require the typed Map key and value' \
    'TypedOperationMisuse.groovy: 13:.*require the typed Map key and value' \
    'TypedOperationMisuse.groovy: 14:.*does not match the selected value'
reject UnknownOperationInput \
    'UnknownOperationInput.groovy: 14:.*requires concrete List or Map source arguments' \
    'UnknownOperationInput.groovy: 15:.*requires concrete List or Map source arguments'
reject TypedOperationResult 'TypedOperationResult.groovy: 9:.*java.lang.Integer is not assignable to java.lang.String'
reject TypedElementResult 'TypedElementResult.groovy: 9:.*GString in place of a String'
reject OperationSelectionMisuse \
    'OperationSelectionMisuse.groovy: 14:.*requires an operation closure or inferred child construction' \
    'OperationSelectionMisuse.groovy: 15:.*Use a typed parameter for a whole collection operation' \
    'OperationSelectionMisuse.groovy: 16:.*Wrap requires a From selector'
reject OperationInputMisuse \
    'OperationInputMisuse.groovy: 12:.*element mode requires a List result' \
    'OperationInputMisuse.groovy: 13:.*does not match the selected value'
reject OperationTyping \
    'OperationTyping.groovy: 12:.*No such property: nmae' \
    'OperationTyping.groovy: 13:.*Cannot assign java.util.Map<playground.CatalogKey, java.lang.String>'
reject OperationScope \
    'OperationScope.groovy: 13:.*through declared donors' \
    'OperationScope.groovy: 14:.*through declared donors'

reject ProjectClosureScope \
    'ProjectClosureScope.groovy: 15:.*through declared donors' \
    'ProjectClosureScope.groovy: 16:.*through declared donors' \
    'ProjectClosureScope.groovy: 17:.*through declared donors' \
    'ProjectClosureScope.groovy: 18:.*through declared donors' \
    'ProjectClosureScope.groovy: 19:.*through properties or methods' \
    'ProjectClosureScope.groovy: 20:.*through properties or methods' \
    'ProjectClosureScope.groovy: 21:.*through declared donors'
reject ProjectClosureOperations \
    'ProjectClosureOperations.groovy: 13:.*cannot assign or update' \
    'ProjectClosureOperations.groovy: 14:.*cannot assign or update' \
    'ProjectClosureOperations.groovy: 15:.*cannot assign or update' \
    'ProjectClosureOperations.groovy: 16:.*requires an explicit receiver'

missing_compiler="$results/missing-compiler.log"
if run -p "$probe/consumer" compileWithoutCompiler >"$missing_compiler" 2>&1; then
    echo 'Expected projection authoring without the compiler to fail' >&2
    exit 1
fi
grep -E 'Could not find class for Transformation Processor .*io.schelm.projection.compiler.CanvasTransform' "$missing_compiler" \
    || { cat "$missing_compiler" >&2; exit 1; }
