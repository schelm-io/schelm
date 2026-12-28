// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.klum.ast.Required;
import com.blackbuild.klum.ast.runtime.KlumObjectSupport;
import com.blackbuild.klum.ast.Validate;
import com.blackbuild.klum.ast.runtime.validation.KlumValidationException;
import com.blackbuild.klum.ast.runtime.validation.KlumValidationResult;
import jakarta.validation.Constraint;
import io.schelm.api.FactRegistrationFailure;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Modifier;
import java.util.*;

/** Transitional result-owner capture pending KlumAST #1151; no Model graph inspection or validation. */
public final class ModelValidationDiagnostics implements AutoCloseable {
    private static final int MAX_RESULTS = 128, MAX_DIAGNOSTICS = 8;
    private static final ThreadLocal<ModelValidationDiagnostics> CURRENT = new ThreadLocal<>();
    private record Owner(Class<?> type, int occurrence, String relationship) {}
    private final ModelValidationDiagnostics previous;
    private final Map<KlumValidationResult, Owner> owners = new IdentityHashMap<>();

    private ModelValidationDiagnostics() {
        previous = CURRENT.get();
        CURRENT.set(this);
    }

    public static ModelValidationDiagnostics capture() { return new ModelValidationDiagnostics(); }

    static void observe(Object instance, KlumValidationResult result) {
        ModelValidationDiagnostics scope = CURRENT.get();
        if (scope == null || scope.owners.size() >= MAX_RESULTS || scope.owners.containsKey(result)) return;
        String relationship = "";
        try {
            var declaration = KlumObjectSupport.of(instance).getStructure().getOwningRelationship();
            if (declaration.isPresent()) {
                var field = declaration.get();
                Class<?> fieldType = field.getDeclaringClass().getDeclaredField(field.getName()).getType();
                relationship = text(field.getDeclaringClass().getName(), 120) + "#" + text(field.getName(), 120)
                        + (Collection.class.isAssignableFrom(fieldType) || Map.class.isAssignableFrom(fieldType) ? "[*]" : "") + " -> ";
            }
        } catch (Exception | LinkageError | AssertionError unavailable) {
            // Owning declaration is optional; never use an input-derived path as its substitute.
        }
        scope.owners.put(result, new Owner(instance.getClass(), scope.owners.size() + 1, relationship));
    }

    /** Each source role has its own bounded capture. */
    public void clear() { owners.clear(); }

    private record Candidate(Owner owner, String member, Validate.Level level, FactRegistrationFailure registration) {}

    /** Projection is optional advice: no projection error may replace the actual failure. */
    public List<ModelRenderFailure.ValidationDiagnostic> project(Throwable failure) {
        var candidates = new ArrayList<Candidate>();
        boolean omitted = false;
        int results = 0, issues = 0;
        try {
            var visited = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
            scan: for (Throwable current = failure; current != null && visited.size() < 12 && visited.add(current); current = current.getCause()) {
                if (!(current instanceof KlumValidationException validation)) continue;
                for (var result : validation.getValidationResults()) {
                    if (++results > MAX_RESULTS) { omitted = true; break scan; }
                    for (var issue : result.getIssues()) {
                        if (++issues > 4096) { omitted = true; break scan; }
                        if (issue.getLevel() == null || issue.getLevel() == Validate.Level.NONE) continue;
                        // m.5 stores exceptions from authored validation in the issue, outside the cause chain.
                        var registration = issue.getException() instanceof FactRegistrationFailure fact ? fact : null;
                        candidates.add(new Candidate(owners.get(result), issue.getMember(), issue.getLevel(), registration));
                        candidates.sort(Comparator.comparing(Candidate::level).reversed());
                        if (candidates.size() > MAX_DIAGNOSTICS) {
                            candidates.removeLast();
                            omitted = true;
                        }
                    }
                }
            }
        } catch (Exception | LinkageError | AssertionError unavailable) {
            omitted = true;
        }
        var found = new ArrayList<ModelRenderFailure.ValidationDiagnostic>();
        int limit = omitted ? MAX_DIAGNOSTICS - 1 : MAX_DIAGNOSTICS;
        for (var candidate : candidates.subList(0, Math.min(candidates.size(), limit))) {
            try {
                var diagnostic = candidate.registration == null ? diagnostic(candidate.owner, candidate.member)
                        : registrationDiagnostic(candidate.registration);
                found.add(new ModelRenderFailure.ValidationDiagnostic(diagnostic.location(),
                        candidate.level.name() + ": " + diagnostic.advice()));
            } catch (Exception | LinkageError | AssertionError unavailable) {
                found.add(new ModelRenderFailure.ValidationDiagnostic("Model", "validation finding; declaration metadata unavailable"));
            }
        }
        if (omitted) found.add(new ModelRenderFailure.ValidationDiagnostic("Model",
                "additional validation diagnostics or declaration metadata omitted (reporting limit)"));
        return List.copyOf(found);
    }

    private static ModelRenderFailure.ValidationDiagnostic registrationDiagnostic(FactRegistrationFailure failure) {
        String reason = failure.getRepeatedInstance() ? "Repeated Fact instance" : "Duplicate Fact key";
        return new ModelRenderFailure.ValidationDiagnostic("Fact inventory", reason + " "
                + text(Objects.toString(failure.getKey(), "<unknown>"), 512)
                + " at " + text(Objects.toString(failure.getFirstOrigin(), "<unknown>"), 1026)
                + " and " + text(Objects.toString(failure.getSecondOrigin(), "<unknown>"), 1026));
    }

    private static ModelRenderFailure.ValidationDiagnostic diagnostic(Owner owner, String member) {
        if (owner == null) return new ModelRenderFailure.ValidationDiagnostic(
                "Model", "validation finding; declaration metadata unavailable");
        AnnotatedElement declaration = null;
        String name = null;
        boolean methodTarget = member != null && member.endsWith("()");
        for (Class<?> type = owner.type; type != null && type != Object.class; type = type.getSuperclass()) {
            if (methodTarget) {
                for (var method : type.getDeclaredMethods()) {
                    if (!method.isSynthetic() && !Modifier.isStatic(method.getModifiers())
                            && method.getParameterCount() == 0 && (method.getName() + "()").equals(member)) {
                        declaration = method;
                        name = method.getName() + "()";
                        break;
                    }
                }
            } else {
                for (var field : type.getDeclaredFields()) {
                    if (!field.isSynthetic() && !Modifier.isStatic(field.getModifiers()) && field.getName().equals(member)) {
                        declaration = field;
                        name = field.getName();
                        break;
                    }
                }
            }
            if (declaration != null) break;
        }
        String location = owner.relationship + text(owner.type.getName(), 120) + " [Model " + owner.occurrence + "]";
        if (declaration == null) return new ModelRenderFailure.ValidationDiagnostic(location,
                "validation finding; member/rule metadata unavailable");
        location += (methodTarget ? " method " : "#") + text(name, 120);
        Class<?> declaringType = ((java.lang.reflect.Member) declaration).getDeclaringClass();
        if (declaringType != owner.type) location += " (declared by " + text(declaringType.getName(), 120) + ")";
        return new ModelRenderFailure.ValidationDiagnostic(location, methodTarget
                ? "finding at declared method; finding origin unavailable"
                : advice(declaration) + "; declaration only; finding origin unavailable");
    }

    private static String advice(AnnotatedElement declaration) {
        Validate validate = declaration.getAnnotation(Validate.class);
        Required required = declaration.getAnnotation(Required.class);
        var beanConstraints = Arrays.stream(declaration.getDeclaredAnnotations())
                .filter(annotation -> annotation.annotationType().isAnnotationPresent(Constraint.class)).toList();
        // Public 4.3.0-m.3 synthesizes this exact mirror for @Required and rejects authored pairs.
        // Other/nonmatching metadata must not be silently coalesced.
        boolean requiredMirror = required != null && validate != null
                && validate.value() == Validate.GroovyTruth.class
                && validate.message().equals(required.value()) && validate.level() == required.level();
        int klumDeclarations = (validate != null ? 1 : 0) + (required != null ? 1 : 0) - (requiredMirror ? 1 : 0);
        if (beanConstraints.size() + klumDeclarations > 1)
            return "validation finding; multiple declared constraints; failing rule metadata unavailable";
        if (validate != null && !validate.message().isBlank())
            return "validation finding; declared rule: " + text(validate.message(), 240);
        if (required != null && !required.value().isBlank())
            return "validation finding; declared rule: " + text(required.value(), 240);
        if (required != null || (validate != null && validate.value() == Validate.GroovyTruth.class))
            return "validation finding; declared requirement: value must be set";
        if (beanConstraints.size() == 1) {
            Annotation annotation = beanConstraints.getFirst();
            try {
                Object message = annotation.annotationType().getMethod("message").invoke(annotation);
                if (message instanceof String literal && !literal.isBlank()
                        && !literal.contains("{") && !literal.contains("}"))
                    return "validation finding; declared rule: " + text(literal, 240);
            } catch (ReflectiveOperationException unavailable) {
                // No public literal message contract; retain controlled advice.
            }
            if (annotation.annotationType().getName().equals("jakarta.validation.constraints.NotBlank"))
                return "validation finding; declared requirement: must not be blank";
        }
        return "validation finding; review the declared constraint on this member";
    }

    /** Presentation escaping of deliberately admitted declaration facts; never general-purpose redaction. */
    static String text(String value, int limit) {
        var output = new StringBuilder();
        PrimitiveIterator.OfInt points = value.codePoints().iterator();
        int count = 0;
        while (points.hasNext() && count++ < limit) {
            int point = points.nextInt();
            if (Character.isISOControl(point) || Character.getType(point) == Character.FORMAT
                    || point == 0x2028 || point == 0x2029 || point == '\\')
                output.append(String.format("\\u%04x", point));
            else output.appendCodePoint(point);
        }
        if (points.hasNext()) output.append("… [truncated]");
        return output.toString();
    }

    @Override public void close() {
        owners.clear();
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
