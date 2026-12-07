// SPDX-License-Identifier: MIT
/**
 * The MIT License (MIT)
 *
 * Copyright (c) 2015-2017 Stephan Pauxberger
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package io.schelm.projection.compiler;

import groovy.lang.Delegate;
import io.schelm.projection.Forward;
import io.schelm.projection.Wrap;
import io.schelm.projection.ProjectionForwarding;
import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.AnnotationNode;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.MethodNode;
import org.codehaus.groovy.ast.Parameter;
import org.codehaus.groovy.ast.PropertyNode;
import org.codehaus.groovy.ast.expr.ConstantExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.ListExpression;
import org.codehaus.groovy.classgen.Verifier;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.SyntaxException;
import org.codehaus.groovy.transform.DelegateASTTransformation;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.codehaus.groovy.ast.ClassHelper.make;
import static org.codehaus.groovy.ast.tools.GeneralUtils.args;
import static org.codehaus.groovy.ast.tools.GeneralUtils.callX;
import static org.codehaus.groovy.ast.tools.GeneralUtils.catchS;
import static org.codehaus.groovy.ast.tools.GeneralUtils.classX;
import static org.codehaus.groovy.ast.tools.GeneralUtils.constX;
import static org.codehaus.groovy.ast.tools.GeneralUtils.getAllProperties;
import static org.codehaus.groovy.ast.tools.GeneralUtils.throwS;
import static org.codehaus.groovy.ast.tools.GeneralUtils.tryCatchS;
import static org.codehaus.groovy.ast.tools.GeneralUtils.varX;

/** Adapts KlumWrap's Groovy delegate invocation and setter removal to a live receiver method. */
final class WrapDelegateAdapter {
    private WrapDelegateAdapter() {}

    static void addForwarders(SourceUnit source, ClassNode owner, MethodNode receiver, AnnotationNode declaration) {
        Expression member = declaration.getMember("members");
        List<Expression> includes = member instanceof ListExpression list ? list.getExpressions()
                : member == null ? List.of() : List.of(member);
        if (includes.isEmpty()) {
            source.addErrorAndContinue(new SyntaxException("Forwarding needs an explicit nonempty member list", declaration));
            return;
        }

        Set<String> names = new LinkedHashSet<>();
        List<PropertyNode> properties = getAllProperties(receiver.getReturnType());
        for (Expression included : includes) {
            if (!(included instanceof ConstantExpression value) || !(value.getValue() instanceof String name)
                    || name.isBlank() || name.matches("set[A-Z].*") || !names.add(name)) {
                source.addErrorAndContinue(new SyntaxException(
                        "Expected distinct forwarded names without bean setters", included));
                return;
            }
        }
        for (String name : names) {
            var property = properties.stream().filter(p -> p.getName().equals(name)).findFirst();
            if (hasLocalMember(owner, name)
                    || (property.isPresent() && (hasLocalMember(owner, accessor("get", name))
                    || hasLocalMember(owner, accessor("is", name)) || hasLocalMember(owner, accessor("set", name))))) {
                source.addErrorAndContinue(new SyntaxException("Forwarded member conflicts with " + name, declaration));
                return;
            }
        }

        List<MethodNode> original = List.copyOf(owner.getMethods());
        var annotation = new AnnotationNode(make(Delegate.class));
        annotation.setSourcePosition(declaration);
        annotation.setMember("interfaces", constX(false));
        annotation.setMember("includes", new ListExpression(includes));
        delegateToDelegate(source, receiver, annotation);
        removeDelegatedSetters(owner, properties, original);
        List<MethodNode> generated = owner.getMethods().stream().filter(method -> !original.contains(method)).toList();
        Set<MethodNode> claimed = new LinkedHashSet<>();
        for (String name : names) {
            List<MethodNode> matches = generated.stream().filter(method -> method.getName().equals(name)
                    || method.getName().equals(accessor("get", name))
                    || method.getName().equals(accessor("is", name))).toList();
            if (matches.size() != 1 || !claimed.add(matches.getFirst())) {
                source.addErrorAndContinue(new SyntaxException(
                        "Expected one forwarded property or method for " + name, declaration));
            }
        }
        generated.forEach(method -> addFailureContext(owner, method));
    }

    private static boolean hasLocalMember(ClassNode owner, String name) {
        if (!owner.getMethods(name).isEmpty()) return true;
        return owner.getFields().stream().filter(field -> field.getAnnotations(make(Forward.class)).isEmpty()
                        && field.getAnnotations(make(Wrap.class)).isEmpty())
                .map(field -> field.getName()).anyMatch(field ->
                field.equals(name) || accessor("get", field).equals(name) || accessor("is", field).equals(name)
                        || accessor("set", field).equals(name));
    }

    private static String accessor(String prefix, String property) {
        return prefix + Verifier.capitalize(property);
    }

    private static void removeDelegatedSetters(ClassNode owner, List<PropertyNode> properties, List<MethodNode> original) {
        for (PropertyNode delegatedProperty : properties) {
            List<MethodNode> setters = List.copyOf(owner.getMethods("set" + Verifier.capitalize(delegatedProperty.getName())));
            for (MethodNode setter : setters) {
                if (setter.getDeclaringClass().equals(owner) && !original.contains(setter))
                    owner.removeMethod(setter);
            }
        }
    }

    private static void delegateToDelegate(SourceUnit source, MethodNode receiver, AnnotationNode annotation) {
        ASTNode[] astNodes = new ASTNode[]{annotation, receiver};
        new DelegateASTTransformation().visit(astNodes, source);
    }

    private static void addFailureContext(ClassNode owner, MethodNode method) {
        var failure = new Parameter(make(Exception.class), "$forwardFailure");
        var label = constX(owner.getName() + "." + method.getName());
        var caught = throwS(callX(classX(ProjectionForwarding.class), "failed", args(label, varX(failure))));
        var guarded = tryCatchS(method.getCode());
        guarded.addCatch(catchS(failure, caught));
        method.setCode(guarded);
    }
}
