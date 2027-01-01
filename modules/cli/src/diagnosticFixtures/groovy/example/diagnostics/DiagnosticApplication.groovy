// SPDX-License-Identifier: Apache-2.0
package example.diagnostics

import com.blackbuild.klum.ast.*
import io.schelm.api.*
import io.schelm.renderer.JointPreparer
import io.schelm.renderer.PreparedValueProvider
import io.schelm.renderexec.PreparedValues
import io.schelm.renderexec.RunKey
import io.schelm.binding.Provides
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern

/** Neutral Supplier/Application authoring probe; no adopter sources or cron dependency. */
@DSL class DiagnosticApplication extends Application {
    Supplier supplier
}
/** Joint fixture checks the selected pair and provides optional malformed declarations for CLI diagnostics. */
final class DiagnosticPreparation implements JointPreparer<DiagnosticApplication, Environment> {
    @Override
    Object prepare(PackageMetadata metadata, DiagnosticApplication application, Environment environment, FactBindings bindings) {
        if (application.version == 'incompatible' && environment.name == 'test') {
            throw new IllegalArgumentException('Selected Environment cannot deploy this revision')
        }
        switch (application.version) {
            case 'duplicate-provision': return new DuplicateProvisions()
            case 'incompatible-provision': return new InvalidProvisions()
            case 'provider-exception':
                throw new IllegalStateException('SECRET_PROVIDER_EXCEPTION')
        }
        application
    }
}
final class DuplicateProvisions {
    @Provides String first() { 'SECRET_FIRST_VALUE' }
    @Provides String second() { 'SECRET_SECOND_VALUE' }
}
final class InvalidProvisions implements PreparedValueProvider {
    @Override List<PreparedValues.Value> providedValues() {
        [new PreparedValues.Value(new RunKey('example/invalid', Number), 'SECRET_INVALID_VALUE',
            'invalid\n\u202e' + ('x' * 160) + 'TRUNCATED_IDENTIFIER')]
    }
}
@DSL class Supplier {
    List<Worker> workers
    Map<String, KeyedWorker> keyedWorkers
}
@DSL abstract class WorkerBase {
    @Required @Struct.Required CronSchedule orphanCleanupCron
}
@DSL class Worker extends WorkerBase {
    @NotBlank(message = 'SECRET_BEAN_MESSAGE ${validatedValue}') String label = 'neutral'
    @Pattern(regexp = 'safe', message = 'SECRET_CUSTOM_BEAN ${validatedValue}') String token = 'safe'
    @Pattern(regexp = 'safe', message = 'literalRule must equal safe') String literalRule = 'safe'
    @Validate(value = { it == null || it > 0 }, message = 'parallelism must be positive') Integer parallelism
    @Validate(value = { it == null || it > 0 }, message = 'bounded rule\n\u001b[31m\u202exxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx') Integer boundedRule
    @Converters(includeConstructors = true) ConstructedValue construction
    MarkedValue special
    AmbiguousValue ambiguous
    ConventionOnlyValue conventional
    Integer minimum = 1
    Integer maximum = 2
    @Validate void rangeIsOrdered() {
        assert minimum <= maximum : 'SECRET_RULE_MESSAGE ' + label
    }
}
@DSL class KeyedWorker extends WorkerBase {
    @Key String name
}
class CronSchedule {
    final String expression
    private CronSchedule(String expression) { this.expression = expression }
    @Converter static CronSchedule from(String expression) {
        if (expression == 'broken-runtime') throw new IllegalStateException('SECRET_INTERNAL_FAILURE')
        if (expression != '0 0 * * *')
            throw new IllegalArgumentException('Expected five cron fields: ' + expression)
        new CronSchedule(expression)
    }
}

class ConstructedValue {
    final String value
    ConstructedValue(String value) {
        if (value != 'valid') throw new IllegalArgumentException('SECRET_CONSTRUCTOR_REJECTION')
        this.value = value
    }
}
class MarkedValue {
    @Converter static MarkedValue decode(String value) {
        throw new IllegalArgumentException('marked value could not be decoded')
    }
}
class AmbiguousValue {
    @Converter static AmbiguousValue from(String value) { from([value: value]) }
    @Converter static AmbiguousValue from(Map value) {
        throw new IllegalArgumentException('SECRET_OVERLOAD_FAILURE')
    }
}

class ConventionOnlyValue {
    static ConventionOnlyValue from(String value) {
        throw new IllegalArgumentException('SECRET_UNMARKED_FACTORY')
    }
}
