// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler;

import io.schelm.projection.CanvasConstructor;

import java.io.IOException;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;

/** Generates IntelliJ GDSL for explicitly selected, finished Canvas classes. */
public final class GenerateCanvasGdsl {
    private GenerateCanvasGdsl() {}

    public static void main(String[] args) throws IOException, ClassNotFoundException {
        if (args.length < 2) {
            throw new IllegalArgumentException("Usage: GenerateCanvasGdsl <output.gdsl> <canvas-binary-name>...");
        }

        generate(Path.of(args[0]), GenerateCanvasGdsl.class.getClassLoader(), Arrays.copyOfRange(args, 1, args.length));
    }

    static void generate(Path output, ClassLoader loader, String... canvasNames) throws IOException, ClassNotFoundException {
        StringBuilder descriptor = new StringBuilder(
                "// Generated Canvas constructor signatures. Do not edit.\n"
                        + "import com.intellij.patterns.PsiJavaPatterns\n\n");
        for (String name : Arrays.stream(canvasNames).distinct().sorted().toList()) {
            appendConstructor(descriptor, Class.forName(name, false, loader));
        }
        Files.createDirectories(output.toAbsolutePath().getParent());
        Files.writeString(output, descriptor);
    }

    private static void appendConstructor(StringBuilder descriptor, Class<?> canvas) {
        String qualifiedName = canvas.getCanonicalName();
        if (qualifiedName == null || (canvas.isMemberClass() && !Modifier.isStatic(canvas.getModifiers()))) {
            throw new IllegalArgumentException("Cannot generate Canvas GDSL for " + canvas.getName()
                    + ": select a top-level or static nested Canvas class");
        }

        var marked = Arrays.stream(canvas.getDeclaredConstructors())
                .filter(candidate -> candidate.isAnnotationPresent(CanvasConstructor.class))
                .toList();
        if (marked.size() != 1) {
            throw new IllegalArgumentException("Expected exactly one @CanvasConstructor on "
                    + canvas.getName() + ", found " + marked.size());
        }
        var constructor = marked.getFirst();
        if (!Modifier.isPublic(constructor.getModifiers()) || constructor.getParameterCount() == 0) {
            throw new IllegalArgumentException("Expected a public @CanvasConstructor with donor parameters on "
                    + canvas.getName());
        }
        Parameter[] donors = constructor.getParameters();
        if (Arrays.stream(donors).anyMatch(parameter -> !parameter.isNamePresent())) {
            throw new IllegalArgumentException("Compile " + canvas.getName()
                    + " with Groovy's parameters option enabled to generate Canvas GDSL");
        }

        String owner = quote(qualifiedName);
        String params = Arrays.stream(donors)
                .map(donor -> quote(donor.getName()) + ": " + quote(typeName(
                        donor.getParameterizedType(), canvas.getName() + " donor '" + donor.getName() + "'")))
                .collect(Collectors.joining(", "));
        descriptor.append("""
                contribute(ctype: PsiJavaPatterns.psiClass().withQualifiedName(%s)) {
                    constructor name: %s, containingClass: %s, params: [%s]
                }

                """.formatted(owner, quote(canvas.getSimpleName()), owner, params));
    }

    private static String typeName(Type type, String donor) {
        return switch (type) {
            case Class<?> named -> named.getCanonicalName();
            case GenericArrayType array -> typeName(array.getGenericComponentType(), donor) + "[]";
            case ParameterizedType generic -> {
                Class<?> raw = (Class<?>) generic.getRawType();
                String name = generic.getOwnerType() == null
                        ? raw.getCanonicalName()
                        : typeName(generic.getOwnerType(), donor) + "." + raw.getSimpleName();
                String args = Arrays.stream(generic.getActualTypeArguments())
                        .map(argument -> typeName(argument, donor)).collect(Collectors.joining(", "));
                yield args.isEmpty() ? name : name + "<" + args + ">";
            }
            case WildcardType wildcard -> {
                if (wildcard.getLowerBounds().length != 0) {
                    yield "? super " + typeName(wildcard.getLowerBounds()[0], donor);
                }
                Type bound = wildcard.getUpperBounds()[0];
                yield bound == Object.class ? "?" : "? extends " + typeName(bound, donor);
            }
            case TypeVariable<?> variable -> throw new IllegalArgumentException("Cannot generate Canvas GDSL for "
                    + donor + ": type variable '" + variable.getName() + "' requires the Canvas type context");
            default -> throw new IllegalArgumentException("Cannot generate Canvas GDSL for "
                    + donor + ": unsupported type " + type.getTypeName());
        };
    }

    private static String quote(String text) {
        return "'" + text.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }
}
