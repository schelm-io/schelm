// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler;

import io.schelm.projection.Project;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.GenericsType;
import org.codehaus.groovy.ast.MethodNode;
import org.codehaus.groovy.ast.expr.ArgumentListExpression;
import org.codehaus.groovy.ast.expr.BinaryExpression;
import org.codehaus.groovy.ast.expr.ConstantExpression;
import org.codehaus.groovy.ast.expr.ConstructorCallExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.FieldExpression;
import org.codehaus.groovy.ast.expr.GStringExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.SyntaxException;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;

import static org.codehaus.groovy.ast.ClassHelper.GSTRING_TYPE;
import static org.codehaus.groovy.ast.ClassHelper.getWrapper;
import static org.codehaus.groovy.ast.ClassHelper.isPrimitiveType;
import static org.codehaus.groovy.ast.ClassHelper.make;
import static org.codehaus.groovy.ast.tools.GenericsUtils.buildWildcardType;
import static org.codehaus.groovy.transform.stc.StaticTypeCheckingSupport.implementsInterfaceOrIsSubclassOf;
import static org.codehaus.groovy.transform.stc.StaticTypesMarker.DIRECT_METHOD_CALL_TARGET;
import static org.codehaus.groovy.transform.stc.StaticTypesMarker.INFERRED_TYPE;

final class ProjectionTypeCheck {
    private ProjectionTypeCheck() {}

    static void verify(SourceUnit source, List<BinaryExpression> assignments) {
        for (BinaryExpression assignment : assignments) {
            Expression value = assignment.getRightExpression();
            if (value instanceof ConstructorCallExpression child && Boolean.TRUE.equals(child.getNodeMetaData(Project.class))) {
                MethodNode target = child.getNodeMetaData(DIRECT_METHOD_CALL_TARGET);
                var arguments = (ArgumentListExpression) child.getArguments();
                if (target == null || target.getParameters().length != arguments.getExpressions().size()) {
                    source.addErrorAndContinue(new SyntaxException("Expected a child constructor matching the donor arguments", child));
                    continue;
                }
                for (int i = 0; i < target.getParameters().length; i++) {
                    requireAssignable(source, arguments.getExpression(i), target.getParameters()[i].getOriginType());
                }
            } else {
                var slot = (FieldExpression) assignment.getLeftExpression();
                requireAssignable(source, value, slot.getField().getOriginType());
            }
        }
    }

    static void verifyOperationInput(SourceUnit source, Expression selected, boolean whole) {
        ClassNode type = inferredType(selected);
        if (type == null) return;
        boolean collection = implementsInterfaceOrIsSubclassOf(type, make(Collection.class))
                || implementsInterfaceOrIsSubclassOf(type, make(Map.class));
        if (whole != collection) {
            source.addErrorAndContinue(new SyntaxException(whole
                    ? "Project wholeCollection requires a collection or Map source"
                    : "Project on a collection or Map source with a scalar result requires wholeCollection = true", selected));
        }
    }

    static void verifyElements(SourceUnit source, Expression value, Class<?> container, ClassNode donor) {
        ClassNode selected = inferredType(value);
        ClassNode[] types = sourceArguments(selected, container);
        if (types == null) {
            source.addErrorAndContinue(new SyntaxException(containerShape(container, "source"), value));
            return;
        }
        requireAssignable(source, value, types[0], donor, container.getSimpleName() + " projection element type ");
    }

    static void verifyMap(SourceUnit source, Expression value, ClassNode key, ClassNode donor) {
        ClassNode[] types = sourceArguments(inferredType(value), Map.class);
        if (types == null) {
            source.addErrorAndContinue(new SyntaxException(containerShape(Map.class, "source"), value));
            return;
        }
        requireAssignable(source, value, types[0], key, "Map projection key type ");
        requireAssignable(source, value, types[1], donor, "Map projection value type ");
    }

    static String containerShape(Class<?> container, String role) {
        String name = container.getSimpleName();
        String shape = container == Map.class ? "Map<K,V> with concrete key and value types"
                : name + "<E> with a concrete element type";
        if (role.equals("source") && container == Map.class) {
            shape += " (also supports SortedMap<K,V> and NavigableMap<K,V>)";
        } else if (role.equals("source") && container == Set.class) {
            shape += " (also supports SortedSet<E>, NavigableSet<E> and EnumSet<E>)";
        }
        return name + " projection " + role + " must be " + shape;
    }

    private static ClassNode[] sourceArguments(ClassNode type, Class<?> container) {
        if (type == null) return null;
        List<Class<?>> admitted = container == Set.class
                ? List.of(Set.class, SortedSet.class, NavigableSet.class, EnumSet.class)
                : container == Map.class ? List.of(Map.class, SortedMap.class, NavigableMap.class) : List.of(List.class);
        if (admitted.stream().noneMatch(candidate -> type.equals(make(candidate)))) return null;
        ClassNode[] types = containerArguments(type, container == Map.class ? 2 : 1);
        if (types != null && type.equals(make(EnumSet.class)) && !types[0].isEnum()) return null;
        return types;
    }

    static ClassNode[] containerArguments(ClassNode type, int arity) {
        GenericsType[] arguments = type.getGenericsTypes();
        if (arguments == null || arguments.length != arity) return null;
        ClassNode[] types = new ClassNode[arity];
        for (int i = 0; i < arity; i++) {
            GenericsType argument = arguments[i];
            ClassNode argumentType = argument.getType();
            if (argument.isWildcard() || argument.isPlaceholder() || !concreteReference(argumentType)) return null;
            types[i] = argumentType;
        }
        return types;
    }

    static boolean concreteReference(ClassNode type) {
        // An enum or other concrete class can extend a parameterized superclass.
        return !type.isGenericsPlaceHolder() && !type.isArray() && !isPrimitiveType(type)
                && type.getGenericsTypes() == null && type.redirect().getGenericsTypes() == null;
    }

    private static ClassNode inferredType(Expression value) {
        ClassNode inferred = value.getNodeMetaData(INFERRED_TYPE);
        if (inferred != null) return inferred;
        if (value instanceof VariableExpression variable) return variable.getOriginType();
        if (value instanceof ConstructorCallExpression constructor
                && constructor.getNodeMetaData(DIRECT_METHOD_CALL_TARGET) != null) {
            return constructor.getType();
        }
        if (value instanceof ConstantExpression literal && !literal.isNullExpression()) return literal.getType();
        if (value instanceof GStringExpression) return GSTRING_TYPE;
        return null;
    }

    static void requireAssignable(SourceUnit source, Expression value, ClassNode target) {
        ClassNode inferred = inferredType(value);
        if (inferred == null) {
            source.addErrorAndContinue(new SyntaxException("Cannot infer type of projection selector", value));
            return;
        }
        requireAssignable(source, value, inferred, target, "Projection selector type ");
    }

    private static void requireAssignable(
            SourceUnit source, Expression value, ClassNode inferred, ClassNode target, String diagnostic) {
        ClassNode actual = getWrapper(inferred);
        ClassNode required = getWrapper(target);
        // Use the types inferred by Groovy while excluding Groovy's assignment coercions.
        if (!implementsInterfaceOrIsSubclassOf(actual, required)
                || (required.isUsingGenerics() && !buildWildcardType(required).isCompatibleWith(actual))) {
            source.addErrorAndContinue(new SyntaxException(diagnostic + actual.toString(false)
                    + " is not assignable to " + required.toString(false), value));
        }
    }
}
