// SPDX-License-Identifier: Apache-2.0
package io.schelm.cli

import com.blackbuild.klum.ast.Required
import com.blackbuild.klum.ast.Struct
import com.fasterxml.jackson.core.JsonProcessingException
import groovy.transform.CompileStatic

import java.lang.reflect.Modifier

/** Bounded advice after the descriptor Schema rejected input; never an acceptance validator. */
@CompileStatic
final class DescriptorDiagnostics {
    private static final Set<Class<?>> SECTIONS = [GitOpsDescriptor, PackageSelection, ModelSources, RenderSelection] as Set<Class<?>>
    private DescriptorDiagnostics() {}

    static DescriptorProblem describe(File source, Map<?, ?> parsed, Throwable cause) {
        List<String> facts = []
        if (!source.isFile()) {
            facts.add('file is missing or is not a regular file')
        } else if (!source.canRead()) {
            facts.add('file is not readable; check filesystem access')
        } else if (parsed == null) {
            facts.add('expected a YAML mapping; check syntax, indentation and duplicate members')
            def visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>())
            Throwable current = cause
            for (int depth = 0; current != null && depth < 8 && visited.add(current); depth++, current = current.cause) {
                if (current instanceof JsonProcessingException) {
                    def location = ((JsonProcessingException) current).location
                    if (location != null && location.lineNr > 0 && location.columnNr > 0) {
                        facts.add('YAML error at line ' + location.lineNr + ', column ' + location.columnNr)
                        break
                    }
                }
            }
        } else {
            describeSection(GitOpsDescriptor, parsed, '', facts)
            if (facts.empty) facts.add('construction failed; check descriptor schema constraints')
        }
        new DescriptorProblem(facts, !source.isFile() || !source.canRead(), cause)
    }

    private static void describeSection(Class<?> schema, Map<?, ?> input, String prefix, List<String> facts) {
        // This closed set belongs to the concrete descriptor; no arbitrary type or class selection.
        def fields = schema.declaredFields.findAll { java.lang.reflect.Field field ->
            !field.synthetic && !Modifier.isStatic(field.modifiers) && (field.type == String || SECTIONS.contains(field.type))
        }.sort { java.lang.reflect.Field field -> field.name }
        Set<String> admitted = fields.collect { java.lang.reflect.Field field -> field.name } as Set<String>
        if (input.keySet().any { Object key -> !(key instanceof String) || !admitted.contains(key) }) {
            facts.add('unknown member under ' + (prefix ?: '<root>') + '; admitted members: ' + admitted.join(', '))
        }
        for (java.lang.reflect.Field field : fields) {
            String member = prefix ? prefix + '.' + field.name : field.name
            boolean mandatoryText = field.isAnnotationPresent(MandatoryInput)
            boolean required = mandatoryText || field.isAnnotationPresent(Required) || field.isAnnotationPresent(Struct.Required)
            Object value = input.get(field.name)
            if (!input.containsKey(field.name) || value == null) {
                if (required) facts.add(member + (field.type == String ? ' is required and must contain nonblank text' : ' is required and must be a mapping'))
                continue
            }
            if (field.type == String) {
                if (!(value instanceof String)) facts.add(member + ' must be text')
                else if (mandatoryText && ((String) value).isBlank()) facts.add(member + ' must not be blank')
            } else if (!(value instanceof Map)) {
                facts.add(member + ' must be a mapping')
            } else {
                describeSection(field.type, (Map<?, ?>) value, member, facts)
            }
        }
    }
}
