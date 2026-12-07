// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler;

import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.GenericsType;
import org.codehaus.groovy.ast.MethodNode;
import org.codehaus.groovy.ast.Parameter;
import org.codehaus.groovy.ast.expr.ClosureExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.classgen.VariableScopeVisitor;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.SyntaxException;
import org.codehaus.groovy.transform.stc.StaticTypeCheckingVisitor;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.codehaus.groovy.ast.ClassHelper.OBJECT_TYPE;
import static org.codehaus.groovy.ast.ClassHelper.getWrapper;
import static org.codehaus.groovy.ast.ClassHelper.make;
import static org.codehaus.groovy.ast.tools.GeneralUtils.returnS;
import static org.codehaus.groovy.ast.tools.GenericsUtils.buildWildcardType;
import static org.codehaus.groovy.ast.tools.GenericsUtils.makeClassSafeWithGenerics;
import static org.codehaus.groovy.ast.tools.GenericsUtils.parameterizeType;
import static org.codehaus.groovy.transform.stc.StaticTypeCheckingSupport.implementsInterfaceOrIsSubclassOf;

final class ProjectOperation {
    enum Mode { APPLY, LIST_ELEMENT, MAP_VALUE, MAP_KEY_VALUE, MAP_ENTRY }

    private ProjectOperation() {}

    static Mode resolve(SourceUnit source, CompilationUnit compilation, ClassNode owner, Expression selection,
                        Parameter[] donors, ClosureExpression operation) {
        ClassNode input = resolveSourceType(source, compilation, owner, selection, donors);
        if (input == null) return reject(source, operation, "Cannot infer the Project input type");
        Parameter[] parameters = operation.getParameters();
        if (parameters == null || parameters.length > 2) {
            return reject(source, operation, "Project operation requires one parameter, or two typed Map parameters");
        }

        ClassNode list = make(List.class);
        ClassNode map = make(Map.class);
        boolean listInput = assignable(input, list);
        boolean mapInput = assignable(input, map);
        boolean collection = listInput || mapInput || assignable(input, make(Collection.class));
        if (parameters.length == 0 || parameters.length == 1 && parameters[0].isDynamicTyped()) {
            if (listInput) return Mode.LIST_ELEMENT;
            if (mapInput) return Mode.MAP_VALUE;
            return collection ? reject(source, operation, "Use a typed parameter for a whole collection operation")
                    : Mode.APPLY;
        }

        if (parameters.length == 2) {
            GenericsType[] arguments = mapInput ? arguments(input, map, 2) : null;
            if (arguments != null && !parameters[0].isDynamicTyped() && !parameters[1].isDynamicTyped()
                    && assignable(arguments[0].getType(), parameters[0].getOriginType())
                    && assignable(arguments[1].getType(), parameters[1].getOriginType())) {
                return Mode.MAP_KEY_VALUE;
            }
            return reject(source, operation, "Two Project parameters require the typed Map key and value");
        }

        ClassNode parameter = parameters[0].getOriginType();
        List<Mode> matches = new ArrayList<>();
        if (assignable(input, parameter)) matches.add(Mode.APPLY);
        if (listInput || mapInput) {
            GenericsType[] arguments = listInput ? arguments(input, list, 1) : arguments(input, map, 2);
            if (arguments == null) {
                return reject(source, operation, "Typed Project requires concrete List or Map source arguments to select a mode");
            }
            if (listInput) {
                if (assignable(arguments[0].getType(), parameter)) matches.add(Mode.LIST_ELEMENT);
            } else {
                if (assignable(arguments[1].getType(), parameter)) matches.add(Mode.MAP_VALUE);
                var entry = makeClassSafeWithGenerics(make(Map.Entry.class), arguments);
                if (assignable(entry, parameter)) matches.add(Mode.MAP_ENTRY);
            }
        }
        if (matches.size() == 1) return matches.getFirst();
        return reject(source, operation, matches.isEmpty()
                ? "Project parameter does not match the selected value or a collection element"
                : "Ambiguous Project parameter matches multiple input modes; use a more specific type");
    }

    private static ClassNode resolveSourceType(SourceUnit source, CompilationUnit compilation, ClassNode owner,
                                               Expression selected, Parameter[] donors) {
        // Ask Groovy to type-check just the selected expression. This method is not emitted.
        var probe = new MethodNode("$canvas$source", Modifier.PRIVATE, OBJECT_TYPE, donors,
                ClassNode.EMPTY_ARRAY, returnS(selected));
        probe.setDeclaringClass(owner);
        var scopes = new VariableScopeVisitor(source);
        scopes.prepareVisit(owner);
        scopes.visitMethod(probe);
        var checker = new StaticTypeCheckingVisitor(source, owner);
        checker.setCompilationUnit(compilation);
        checker.initialize();
        checker.visitMethod(probe);
        return ProjectionTypeCheck.inferredType(selected);
    }

    private static GenericsType[] arguments(ClassNode source, ClassNode shape, int size) {
        ClassNode resolved = source.equals(shape) ? source : parameterizeType(source, shape);
        GenericsType[] arguments = resolved.getGenericsTypes();
        if (arguments == null || arguments.length != size) return null;
        for (GenericsType argument : arguments) {
            if (argument.isPlaceholder() || argument.isWildcard()) return null;
        }
        return arguments;
    }

    private static boolean assignable(ClassNode actual, ClassNode required) {
        return implementsInterfaceOrIsSubclassOf(getWrapper(actual), getWrapper(required))
                && (!required.isUsingGenerics() || buildWildcardType(required).isCompatibleWith(actual));
    }

    private static Mode reject(SourceUnit source, ClosureExpression closure, String message) {
        source.addErrorAndContinue(new SyntaxException(message, closure));
        return null;
    }
}
