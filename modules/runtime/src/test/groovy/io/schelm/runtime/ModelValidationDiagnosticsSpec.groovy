// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime

import com.blackbuild.klum.ast.*
import com.blackbuild.klum.ast.runtime.validation.*
import static com.blackbuild.klum.ast.runtime.KlumSchemaSupport.klumValidation
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import spock.lang.Specification

class ModelValidationDiagnosticsSpec extends Specification {
    def 'ordinary projection admits inherited declarations and literal advice, never issue text or values'() {
        given:
        def scope = ModelValidationDiagnostics.capture()

        when:
        ReportingNode.Create.With {
            secret 'SECRET_MODEL_VALUE'
            count(-1)
            label ' '
        }

        then:
        def failure = thrown(KlumValidationException)
        def facts = scope.project(failure)
        facts*.location.any { it.contains('ReportingNode [Model 1]#requiredValue (declared by ' + ReportingBase.name + ')') }
        facts*.advice.any { it.contains('value must be set') }
        facts*.advice.any { it.contains('must not be blank') }
        facts*.advice.any { it.contains('declared rule: count must be positive') }
        !facts.toString().contains('SECRET_')

        cleanup:
        scope.close()
    }

    def 'public Required compilation retains one exactly mirrored Validate declaration on #schema.simpleName'() {
        given:
        def field = schema.getDeclaredField(member)
        def required = field.getAnnotation(Required)
        def validate = field.getAnnotation(Validate)

        expect:
        required != null
        validate.value() == Validate.GroovyTruth
        validate.message() == required.value()
        validate.level() == required.level()

        where:
        schema | member
        ReportingBase | 'requiredValue'
        RequiredMirrorProbe | 'value'
    }

    def 'Validate alone remains one declaration without an added Required shortcut'() {
        given:
        def field = ValidateOnlyProbe.getDeclaredField('value')

        expect:
        field.getAnnotation(Required) == null
        field.getAnnotation(Validate).message() == 'validate text'
        field.getAnnotation(Validate).level() == Validate.Level.INFO
    }

    def 'nonmatching Required and Validate metadata is not coalesced'() {
        given:
        def scope = ModelValidationDiagnostics.capture()
        def result = new KlumValidationResult('unavailable')
        result.addIssue(new KlumValidationIssue('unavailable', 'value', 'SECRET_CUSTOM_ISSUE', null, Validate.Level.ERROR))
        ModelValidationDiagnostics.observe(new NonmatchingValidationDeclarations(), result)

        expect:
        def fact = scope.project(new KlumValidationException([result])).first()
        fact.advice.contains('multiple declared constraints')
        fact.advice.contains('finding origin unavailable')
        !fact.advice.contains('first declaration')
        !fact.advice.contains('second declaration')
        !fact.advice.contains('SECRET_')

        cleanup:
        scope.close()
    }

    def 'an explicit custom issue on a satisfied constrained member retains declaration-only advice'() {
        given:
        def scope = ModelValidationDiagnostics.capture()

        when:
        ReportingNode.Create.With {
            requiredValue 'present-and-valid'
            count 1
            label 'neutral'
            reportCustom true
        }

        then:
        def failure = thrown(KlumValidationException)
        def issues = failure.validationResults.collectMany { it.issues as List }
        issues.size() == 1
        issues.first().member == 'requiredValue'
        issues.first().message == 'SECRET_CUSTOM_ISSUE'
        def fact = scope.project(failure).first()
        fact.location.contains('ReportingNode')
        fact.location.contains('declared by ' + ReportingBase.name)
        fact.advice.contains('declared requirement: value must be set')
        fact.advice.contains('declaration only; finding origin unavailable')
        !fact.advice.contains('SECRET_')

        cleanup:
        scope.close()
    }

    def 'an explicit method target is not claimed to be a validation rule'() {
        given:
        def scope = ModelValidationDiagnostics.capture()

        when:
        ReportingNode.Create.With {
            requiredValue 'present-and-valid'
            count 1
            label 'neutral'
            reportHelper true
        }

        then:
        def failure = thrown(KlumValidationException)
        def fact = scope.project(failure).first()
        fact.location.contains(' method helperMethod()')
        fact.advice.contains('finding at declared method; finding origin unavailable')
        !fact.advice.contains('rule')
        !fact.advice.contains('SECRET_')

        cleanup:
        scope.close()
    }

    def 'scopes restore the parent, are thread-local and keep no observations after close'() {
        given:
        def first = new KlumValidationResult('SECRET_SOURCE')
        first.addIssue(new KlumValidationIssue('SECRET_SOURCE', 'requiredValue', 'SECRET_MESSAGE', null, Validate.Level.ERROR))
        def failure = new KlumValidationException([first])
        def outer = ModelValidationDiagnostics.capture()
        ModelValidationDiagnostics.observe(ReportingNode.Create.Template.With {}, first)
        def inner = ModelValidationDiagnostics.capture()

        expect:
        inner.project(failure).first().advice.contains('metadata unavailable')
        def inThread = []
        Thread.start {
            def isolated = ModelValidationDiagnostics.capture()
            try { inThread.add(isolated.project(failure).first().advice) }
            finally { isolated.close() }
        }.join()
        inThread.first().contains('metadata unavailable')

        when:
        inner.close()

        then:
        outer.project(failure).first().location.contains('ReportingNode')

        when:
        outer.close()

        then:
        outer.project(failure).first().advice.contains('metadata unavailable')
    }

    def 'multiple field constraints never identify one as the failed rule without provenance'() {
        given:
        def scope = ModelValidationDiagnostics.capture()

        when:
        ReportingNode.Create.With {
            requiredValue 'present'
            count 1
            label 'neutral'
            constrained 'nonempty-but-invalid'
        }

        then:
        def failure = thrown(KlumValidationException)
        def facts = scope.project(failure)
        facts.first().location.contains('#constrained')
        facts.first().advice.contains('multiple declared constraints')
        !facts.first().advice.contains('value must be set')

        cleanup:
        scope.close()
    }

    def 'errors take priority over lower severity findings within the output bound'() {
        given:
        def scope = ModelValidationDiagnostics.capture()
        def results = []
        9.times { index ->
            def result = new KlumValidationResult('SECRET_SOURCE')
            result.addIssue(new KlumValidationIssue('SECRET_SOURCE', 'requiredValue', 'SECRET_MESSAGE', null,
                    index == 8 ? Validate.Level.ERROR : Validate.Level.INFO))
            ModelValidationDiagnostics.observe(ReportingNode.Create.Template.With {}, result)
            results.add(result)
        }

        expect:
        def facts = scope.project(new KlumValidationException(results))
        facts.first().advice.startsWith('ERROR:')
        facts.size() == 8
        facts.last().advice.contains('reporting limit')

        cleanup:
        scope.close()
    }

    def 'a failure beyond the capture and scan bound retains an explicit reporting fallback'() {
        given:
        def scope = ModelValidationDiagnostics.capture()
        def results = []
        129.times { index ->
            def result = new KlumValidationResult('SECRET_SOURCE')
            if (index == 128) result.addIssue(new KlumValidationIssue('SECRET_SOURCE', 'requiredValue', 'SECRET_MESSAGE', null, Validate.Level.ERROR))
            ModelValidationDiagnostics.observe(ReportingNode.Create.Template.With {}, result)
            results.add(result)
        }

        expect:
        def facts = scope.project(new KlumValidationException(results))
        facts.size() == 1
        facts.first().advice.contains('reporting limit')
        !facts.toString().contains('SECRET_')

        cleanup:
        scope.close()
    }

    def 'unknown and injected issue members are not displayed and output is bounded'() {
        given:
        def scope = ModelValidationDiagnostics.capture()
        def result = new KlumValidationResult('SECRET_SOURCE\nINJECTION')
        ModelValidationDiagnostics.observe(ReportingNode.Create.Template.With {}, result)
        100.times { result.addIssue(new KlumValidationIssue('SECRET_SOURCE', "SECRET_MEMBER_$it\n", 'SECRET_MESSAGE', null, Validate.Level.ERROR)) }

        expect:
        def facts = scope.project(new KlumValidationException([result]))
        facts.size() <= 8
        !facts.toString().contains('SECRET_')
        facts*.advice.any { it.contains('metadata unavailable') }

        cleanup:
        scope.close()
    }
}

@DSL class ReportingBase {
    @Required String requiredValue
}
@DSL class ReportingNode extends ReportingBase {
    String secret
    boolean reportCustom
    boolean reportHelper
    void helperMethod() {}
    @Validate void reportOtherPolicy() {
        if (reportCustom) klumValidation.errorAt('requiredValue', 'SECRET_CUSTOM_ISSUE')
        if (reportHelper) klumValidation.errorAt('helperMethod()', 'SECRET_CUSTOM_METHOD_ISSUE')
    }
    @Required @Pattern(regexp = 'safe') String constrained = 'safe'
    @Validate(value = { it > 0 }, message = 'count must be positive') Integer count
    @NotBlank String label
}

@DSL class RequiredMirrorProbe {
    @Required(value = 'required text', level = Validate.Level.WARNING) String value
}
@DSL class ValidateOnlyProbe {
    @Validate(message = 'validate text', level = Validate.Level.INFO) String value
}
