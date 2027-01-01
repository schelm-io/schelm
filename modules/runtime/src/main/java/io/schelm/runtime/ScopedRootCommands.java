// SPDX-License-Identifier: Apache-2.0
package io.schelm.runtime;

import com.blackbuild.klum.ast.FieldType;
import com.blackbuild.klum.ast.Struct;
import com.blackbuild.klum.ast.runtime.KlumBuilder;
import com.blackbuild.klum.ast.runtime.SchemaCompilerProvenance;
import com.blackbuild.klum.ast.runtime.generated.GeneratedInput;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.schelm.api.Application;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads the RC.2 generated contract only to reserve root LINK and service-version input names. */
final class ScopedRootCommands {
    static final String COMPILER = "4.3.0-rc.2";
    private static final String BUILDER = "_DSL$Builder";

    record Reserved(Set<String> links, Set<String> version) {}

    private record Name(String origin, String rename, boolean ignored) {}
    private record Writer(String nativeName, Name names, String declaration) {}

    private ScopedRootCommands() {}

    static Reserved read(Class<?> root, List<Field> links) throws ReflectiveOperationException {
        return read(root, links, false);
    }

    static Reserved read(Class<?> root, List<Field> links, boolean managed) throws ReflectiveOperationException {
        Field version = Application.class.getDeclaredField("version");
        var reserved = new ArrayList<>(links);
        reserved.add(version);
        var declarations = new LinkedHashMap<Field, GeneratedInput.Field>();
        var possibleFields = new LinkedHashSet<Field>();
        var operations = new ArrayList<Writer>();
        Struct.Naming.Profile profile = null;

        for (Class<?> model = root; model != Object.class; model = model.getSuperclass()) {
            Class<?> builder = builder(model);
            GeneratedInput.Schema facts = builder.getDeclaredAnnotation(GeneratedInput.Schema.class);
            if (facts == null || facts.version() != 1 || facts.operationCount() < 0)
                throw invalid("Missing or unsupported generated input protocol on " + model.getName());
            var declaredProfile = model.getDeclaredAnnotation(Struct.Naming.class);
            var expectedProfile = declaredProfile == null ? Struct.Naming.Profile.IDENTITY : declaredProfile.value();
            if (facts.namingExplicit() != (declaredProfile != null) || !facts.namingProfile().equals(expectedProfile.name()))
                throw invalid("Inconsistent structured naming profile on " + model.getName());
            if (facts.namingExplicit()) {
                if (profile != null && profile != expectedProfile)
                    throw invalid("Conflicting structured naming profiles on " + root.getName());
                profile = expectedProfile;
            }
            collect(model, builder, facts.operationCount(), declarations, possibleFields, operations);
        }

        boolean profiled = profile == Struct.Naming.Profile.KEBAB_CASE;
        Map<String, Field> owners = new LinkedHashMap<>();
        Set<String> versionNames = new LinkedHashSet<>();
        for (Field field : reserved) {
            var facts = declarations.get(field);
            if (facts == null) throw invalid("Missing generated input association for " + label(field));
            boolean link = !field.equals(version);
            if (link) {
                var relationship = field.getDeclaredAnnotation(com.blackbuild.klum.ast.Field.class);
                if (relationship == null || relationship.value() != FieldType.LINK ||
                        (!facts.ignored() && !facts.exclusion().equals("OWNERSHIP")))
                    throw invalid("Expected an excluded or ignored declared LINK for " + label(field));
                if (profiled && field.getDeclaredAnnotation(Struct.Name.class) == null)
                    throw invalid("An explicit @Struct.Name is required for profiled LINK " + label(field));
            }
            Name name = reflected(field);
            Set<String> spellings = new LinkedHashSet<>();
            spellings.add(field.getName());
            if (!name.rename().isEmpty()) spellings.add(name.rename());
            for (String token : spellings) {
                Field previous = owners.putIfAbsent(token, field);
                if (previous != null && !previous.equals(field))
                    throw collision(token, label(previous), label(field));
            }
            if (!link) versionNames.addAll(spellings);
        }

        // Managed completion asks the native ordinary and Template plans which competing commands survive.
        if (!managed) {
            for (Field field : possibleFields) {
                if (!reserved.contains(field)) {
                    collision(owners, field.getName(), reflected(field), label(field), profiled);
                }
            }
            for (Writer operation : operations) {
                collision(owners, operation.nativeName(), operation.names(), operation.declaration(), profiled);
            }
        }
        Set<String> linkNames = new LinkedHashSet<>(owners.keySet());
        linkNames.removeAll(versionNames);
        return new Reserved(Set.copyOf(linkNames), Set.copyOf(versionNames));
    }

    private static Class<?> builder(Class<?> model) throws ClassNotFoundException {
        if (SchemaCompilerProvenance.findDeclared(model).filter(p -> p.format() == 1 && p.compilerVersion().equals(COMPILER)).isEmpty())
            throw invalid("Expected a Schema compiled by KlumAST " + COMPILER + " for " + model.getName());
        Class<?> builder = Class.forName(model.getName() + BUILDER, false, model.getClassLoader());
        Class<?> parent = model.getSuperclass();
        Class<?> builderParent = parent == Object.class ? KlumBuilder.class
                : Class.forName(parent.getName() + BUILDER, false, parent.getClassLoader());
        var parents = List.of(builder.getInterfaces());
        var variables = builder.getTypeParameters();
        Type bound = variables.length == 0 ? Object.class : variables[variables.length - 1].getBounds()[0];
        if (bound instanceof ParameterizedType type) bound = type.getRawType();
        var source = model.getProtectionDomain().getCodeSource();
        if (source == null || !builder.isInterface() || !Modifier.isPublic(builder.getModifiers()) || bound != model ||
                !parents.contains(builderParent) ||
                parents.stream().anyMatch(type -> type != builderParent && type.getName().endsWith(BUILDER)) ||
                !source.equals(builder.getProtectionDomain().getCodeSource()))
            throw invalid("Inconsistent public Builder association for " + model.getName());
        return builder;
    }

    private static void collect(Class<?> model, Class<?> builder, int operationCount,
                                Map<Field, GeneratedInput.Field> declarations, Set<Field> possibleFields,
                                List<Writer> operations) throws NoSuchFieldException {
        for (Field field : model.getDeclaredFields()) {
            if (!field.isSynthetic() && !Modifier.isStatic(field.getModifiers())) possibleFields.add(field);
        }
        Set<Field> selected = new LinkedHashSet<>();
        int count = 0;
        for (Method method : builder.getDeclaredMethods()) {
            var field = method.getDeclaredAnnotation(GeneratedInput.Field.class);
            if (field != null) {
                Field original = model.getDeclaredField(field.value());
                Name source = reflected(original);
                String emittedRename = source.ignored() ? "" : source.rename();
                if (!possibleFields.contains(original) || !propertyAccessor(method, original) ||
                        !source.origin().equals(field.nameOrigin()) || !emittedRename.equals(field.rename()) ||
                        source.ignored() != field.ignored() || declarations.putIfAbsent(original, field) != null)
                    throw invalid("Inconsistent generated field association for " + label(original));
            }
            var selection = method.getDeclaredAnnotation(GeneratedInput.Selection.class);
            if (selection != null) selected.add(model.getDeclaredField(selection.field()));
            var operation = method.getDeclaredAnnotation(GeneratedInput.Operation.class);
            if (operation != null) {
                count++;
                var name = new Name(operation.nameOrigin(), operation.rename(), operation.ignored());
                verifyName(name);
                operations.add(new Writer(method.getName(), name, model.getName() + "#" + method.getName() + "()"));
            }
        }
        if (count != operationCount || !declarations.keySet().containsAll(selected))
            throw invalid("Incomplete generated input associations for " + model.getName());
    }

    private static boolean propertyAccessor(Method method, Field field) {
        String name = field.getName();
        String capitalized = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        return Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers()) &&
                ((method.getParameterCount() == 0 && (method.getName().equals("get" + capitalized) ||
                        method.getName().equals("is" + capitalized))) ||
                        (method.getParameterCount() == 1 && method.getName().equals("set" + capitalized)));
    }

    private static Name reflected(Field field) {
        var annotation = field.getDeclaredAnnotation(Struct.Name.class);
        var jackson = field.getDeclaredAnnotation(JsonProperty.class);
        String explicit = annotation == null ? "" : annotation.value();
        String json = jackson == null ? "" : jackson.value();
        if (annotation != null && (explicit.isEmpty() || !json.isEmpty() && !json.equals(explicit)))
            throw invalid("Inconsistent explicit name for " + label(field));
        String rename = explicit.isEmpty() ? json : explicit;
        var jsonIgnore = field.getDeclaredAnnotation(JsonIgnore.class);
        if (field.isAnnotationPresent(Struct.Ignore.class)) return new Name("INPUT_IGNORE", rename, true);
        if (jsonIgnore != null && jsonIgnore.value()) return new Name("IGNORE", rename, true);
        return new Name(!explicit.isEmpty() ? "INPUT_NAME" : json.isEmpty() ? "IDENTITY" : "JSON_PROPERTY", rename, false);
    }

    private static void verifyName(Name name) {
        boolean valid = switch (name.origin()) {
            case "IDENTITY" -> !name.ignored() && name.rename().isEmpty();
            case "INPUT_NAME", "JSON_PROPERTY" -> !name.ignored() && !name.rename().isEmpty();
            case "INPUT_IGNORE", "IGNORE" -> name.ignored() && name.rename().isEmpty();
            default -> false;
        };
        if (!valid) throw invalid("Inconsistent generated operation name");
    }

    private static void collision(Map<String, Field> reserved, String nativeName, Name name, String declaration, boolean profiled) {
        if (name.ignored()) return;
        for (var entry : reserved.entrySet()) {
            String token = entry.getKey();
            // The RC.2 profile preserves this fingerprint. A match is conservatively ambiguous.
            boolean ambiguousProfile = profiled && name.rename().isEmpty() && fingerprint(token).equals(fingerprint(nativeName));
            if (token.equals(nativeName) || token.equals(name.rename()) || ambiguousProfile)
                throw collision(token, label(entry.getValue()), declaration);
        }
    }

    private static String fingerprint(String value) {
        var result = new StringBuilder(value.length());
        for (char character : value.toCharArray()) {
            if (character != '-') result.append(character >= 'A' && character <= 'Z' ? (char) (character + ('a' - 'A')) : character);
        }
        return result.toString();
    }

    private static IllegalArgumentException collision(String token, String first, String second) {
        return invalid("Ambiguous reserved structured name '" + token + "' for " + first + " and " + second);
    }

    private static String label(Field field) {
        return field.getDeclaringClass().getName() + "#" + field.getName();
    }

    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException(reason);
    }
}
