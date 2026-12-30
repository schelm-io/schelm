// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import spock.lang.Specification
import spock.lang.TempDir

class DescriptorDiagnosticsSpec extends Specification {
    @TempDir File temporary

    private static final String VALID = '''deploymentId: SECRET_VALUE_SENTINEL
applicationPackage:
  id: app
  version: '1'
  location: SECRET_LOCATOR_SENTINEL
models:
  application: SECRET_MODEL_SENTINEL
render:
  inputs: SECRET_INPUT_SENTINEL
'''

    def setup() {
        new File(temporary, 'schelm-repo.yaml').text = 'stages: {test: {production: false}}\n'
    }

    def 'Schema rejection of #problem yields controlled member advice without authored values'() {
        given:
        File checkout = new File(temporary, 'SECRET_PATH_SENTINEL')
        checkout.mkdirs()
        new File(checkout, 'schelm-repo.yaml').bytes = new File(temporary, 'schelm-repo.yaml').bytes
        new File(checkout, 'schelm.yaml').setText(edit.call(VALID), 'UTF-8')

        when:
        GitOpsRenderer.resolve(checkout)

        then:
        def outer = thrown(OperationFailure)
        outer.stage() == OperationFailure.Stage.DESCRIPTOR
        outer.cause instanceof DescriptorProblem
        def detail = (DescriptorProblem) outer.cause
        detail.advice().contains(advice)
        detail.advice().startsWith('schelm.yaml: ')
        !detail.advice().contains('SECRET_')
        detail.cause != null
        !(detail.cause instanceof DescriptorProblem)

        where:
        problem                  | edit                                                                          | advice
        'missing deployment'     | { it.replace('deploymentId: SECRET_VALUE_SENTINEL\n', '') }                    | 'deploymentId is required and must contain nonblank text'
        'missing models'         | { it.replaceAll('models:\n(?:  .*\n)*', '') }                                  | 'models is required and must be a mapping'
        'missing version'        | { it.replaceFirst("  version: '1'\\n", '') }                                   | 'applicationPackage.version is required and must contain nonblank text'
        'blank version'          | { it.replaceFirst("version: '1'", "version: '  '") }                           | 'applicationPackage.version must not be blank'
        'null required section'  | { it.replaceFirst('applicationPackage:\n(?:  .*\n)*', 'applicationPackage: null\n') } | 'applicationPackage is required and must be a mapping'
        'numeric version'        | { it.replaceFirst("version: '1'", 'version: 42') }                              | 'applicationPackage.version must be text'
        'wrong section shape'    | { it.replaceFirst('models:\n(?:  .*\n)*', 'models: SECRET_VALUE_SENTINEL\n') }  | 'models must be a mapping'
        'wrong optional type'    | { it.replace('inputs: SECRET_INPUT_SENTINEL', 'inputs: [SECRET_VALUE_SENTINEL]') } | 'render.inputs must be text'
        'unknown root member'    | { it + 'SECRET_UNKNOWN_MEMBER_SENTINEL: SECRET_VALUE_SENTINEL\n' }              | 'unknown member under <root>; admitted members:'
        'unknown nested member'  | { it.replace('models:\n', 'models:\n  SECRET_UNKNOWN_MEMBER_SENTINEL: SECRET_VALUE_SENTINEL\n') } | 'unknown member under models; admitted members: application, inputs'
    }

    def 'unparseable #problem keeps safe YAML location advice and the parser cause'() {
        given:
        new File(temporary, 'schelm.yaml').setText(input, 'UTF-8')

        when:
        GitOpsRenderer.resolve(temporary)

        then:
        def outer = thrown(OperationFailure)
        outer.stage() == OperationFailure.Stage.DESCRIPTOR
        def detail = (DescriptorProblem) outer.cause
        detail.advice().contains('expected a YAML mapping; check syntax, indentation and duplicate members')
        !detail.advice().contains('SECRET_')
        if (hasLocation) assert detail.advice().contains('YAML error at line ')
        detail.cause != null

        where:
        problem       | input                                                                                           | hasLocation
        'syntax'      | 'models: [SECRET_VALUE_SENTINEL\n'                                                               | true
        'duplicate'   | 'deploymentId: SECRET_VALUE_SENTINEL\ndeploymentId: SECRET_OTHER_VALUE_SENTINEL\n'                 | true
        'scalar root' | 'SECRET_VALUE_SENTINEL\n'                                                                        | false
    }

    def 'missing descriptor identifies only its fixed source role and retains the original source failure'() {
        when:
        GitOpsRenderer.resolve(temporary)

        then:
        def outer = thrown(OperationFailure)
        outer.stage() == OperationFailure.Stage.DESCRIPTOR
        def detail = (DescriptorProblem) outer.cause
        detail.advice() == 'schelm.yaml: file is missing or is not a regular file'
        detail.cause instanceof java.nio.file.NoSuchFileException
    }

    def 'projection does not classify arbitrary failure text when the parsed structure gives no controlled fact'() {
        given:
        File source = new File(temporary, 'schelm.yaml')
        source.setText(VALID, 'UTF-8')
        Map mapping = io.schelm.api.ModelFileLoader.readYaml(source)
        def original = new IllegalStateException('SECRET_FAILURE_SENTINEL')

        when:
        def detail = DescriptorDiagnostics.describe(source, "schelm.yaml", mapping, original)

        then:
        detail.advice() == 'schelm.yaml: construction failed; check descriptor schema constraints'
        detail.cause.is(original)
        !detail.advice().contains('SECRET_')
    }
}
