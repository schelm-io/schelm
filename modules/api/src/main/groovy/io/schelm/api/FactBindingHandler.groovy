// SPDX-License-Identifier: Apache-2.0
package io.schelm.api

import com.blackbuild.klum.ast.runtime.KlumBuilder
import com.blackbuild.klum.ast.runtime.KlumBuilderSupport
import com.blackbuild.klum.ast.runtime.LifecycleParticipant
import groovy.lang.Closure
import groovy.lang.MissingMethodException
import org.codehaus.groovy.runtime.InvokerHelper

/** Applies the conventional or explicit Environment-Fact mapping. */
final class FactBindingHandler implements LifecycleParticipant.MutationHandler<FactBinding> {
    @Override
    void mutate(LifecycleParticipant.MutationContext<FactBinding> context) {
        KlumBuilder<?> applicationBuilder = context.containingBuilder
        String targetPath = "${KlumBuilderSupport.of(applicationBuilder).modelType.simpleName}.${context.fieldName}"
        Object environmentBuilder = InvokerHelper.getProperty(applicationBuilder, 'environment')
        if (environmentBuilder == null) return

        Map<?, ?> availableFacts = InvokerHelper.getProperty(environmentBuilder, 'facts') as Map<?, ?>
        Map<String, String> bindings = bindings(context)

        bindings.each { String factName, String domainField ->
            Fact fact = availableFacts[factName] as Fact
            if (fact == null) {
                throw missingFact(targetPath, factName, domainField, availableFacts)
            }

            try {
                InvokerHelper.invokeMethod(context.targetBuilder, domainField, fact)
            } catch (MissingMethodException exception) {
                throw incompatibleTarget(targetPath, factName, domainField, fact, exception)
            }
        }
    }

    private static Map<String, String> bindings(
        LifecycleParticipant.MutationContext<FactBinding> context
    ) {
        if (context.annotation.value() == FactBinding.Default) {
            return [(context.fieldName): 'facts']
        }

        Closure<Map<String, String>> bindingClosure = InvokerHelper.invokeConstructorOf(
            context.annotation.value(),
            [null, null] as Object[]
        ) as Closure<Map<String, String>>
        bindingClosure.call()
    }

    private static FactResolutionException missingFact(
        String targetPath,
        String factName,
        String domainField,
        Map<?, ?> availableFacts
    ) {
        List<String> availableNames = availableFacts
            .findAll { _, fact -> fact != null }
            .keySet()
            .collect { it.toString() }
            .sort()
        String available = availableNames ? availableNames.join(', ') : 'none'
        new FactResolutionException(
            "Cannot bind Environment Fact '$factName' to $targetPath.$domainField: " +
                "the selected Environment does not provide it. Available Facts: $available.",
            targetPath,
            factName,
            domainField
        )
    }

    private static FactResolutionException incompatibleTarget(
        String targetPath,
        String factName,
        String domainField,
        Fact fact,
        MissingMethodException cause
    ) {
        new FactResolutionException(
            "Cannot bind Environment Fact '$factName' (${fact.class.simpleName}) to " +
                "$targetPath.$domainField: the Domain Builder exposes no compatible method '$domainField'.",
            targetPath,
            factName,
            domainField,
            cause
        )
    }
}
