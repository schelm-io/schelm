// SPDX-License-Identifier: Apache-2.0
package io.schelm.projection.compiler;

import groovy.transform.CompilationUnitAware;
import groovy.transform.TypeChecked;
import io.schelm.projection.CopyToDonorParameter;
import io.schelm.projection.Donor;
import io.schelm.projection.Forward;
import io.schelm.projection.From;
import io.schelm.projection.HookSlot;
import io.schelm.projection.Local;
import io.schelm.projection.Project;
import io.schelm.projection.ProjectValues;
import io.schelm.projection.Canvas;
import io.schelm.projection.ProjectionApply;
import io.schelm.projection.CanvasConstructor;
import io.schelm.projection.ProjectionForwarding;
import io.schelm.projection.ProjectionLists;
import io.schelm.projection.ProjectionMaps;
import io.schelm.projection.ProjectionSets;
import io.schelm.projection.Take;
import io.schelm.projection.Wrap;
import org.codehaus.groovy.ast.ASTNode;
import org.codehaus.groovy.ast.AnnotationNode;
import org.codehaus.groovy.ast.AnnotatedNode;
import org.codehaus.groovy.ast.ClassNode;
import org.codehaus.groovy.ast.FieldNode;
import org.codehaus.groovy.ast.MethodNode;
import org.codehaus.groovy.ast.Parameter;
import org.codehaus.groovy.ast.VariableScope;
import org.codehaus.groovy.ast.expr.ArrayExpression;
import org.codehaus.groovy.ast.expr.BinaryExpression;
import org.codehaus.groovy.ast.expr.ClassExpression;
import org.codehaus.groovy.ast.expr.ClosureExpression;
import org.codehaus.groovy.ast.expr.ConstantExpression;
import org.codehaus.groovy.ast.expr.Expression;
import org.codehaus.groovy.ast.expr.ListExpression;
import org.codehaus.groovy.ast.expr.PropertyExpression;
import org.codehaus.groovy.ast.expr.SpreadExpression;
import org.codehaus.groovy.ast.expr.VariableExpression;
import org.codehaus.groovy.ast.stmt.BlockStatement;
import org.codehaus.groovy.ast.stmt.ExpressionStatement;
import org.codehaus.groovy.classgen.VariableScopeVisitor;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilePhase;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.syntax.Token;
import org.codehaus.groovy.syntax.Types;
import org.codehaus.groovy.transform.AbstractASTTransformation;
import org.codehaus.groovy.transform.GroovyASTTransformation;
import org.codehaus.groovy.transform.StaticTypesTransformation;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.codehaus.groovy.ast.ClassHelper.dynamicType;
import static org.codehaus.groovy.ast.ClassHelper.make;
import static org.codehaus.groovy.ast.tools.GeneralUtils.args;
import static org.codehaus.groovy.ast.tools.GeneralUtils.assignS;
import static org.codehaus.groovy.ast.tools.GeneralUtils.callX;
import static org.codehaus.groovy.ast.tools.GeneralUtils.classX;
import static org.codehaus.groovy.ast.tools.GeneralUtils.constX;
import static org.codehaus.groovy.ast.tools.GeneralUtils.ctorX;
import static org.codehaus.groovy.ast.tools.GeneralUtils.fieldX;
import static org.codehaus.groovy.ast.tools.GeneralUtils.propX;
import static org.codehaus.groovy.ast.tools.GeneralUtils.returnS;
import static org.codehaus.groovy.ast.tools.GeneralUtils.varX;
import static org.codehaus.groovy.transform.stc.StaticTypeCheckingSupport.implementsInterfaceOrIsSubclassOf;

@GroovyASTTransformation(phase = CompilePhase.CANONICALIZATION)
public final class CanvasTransform extends AbstractASTTransformation implements CompilationUnitAware {
    private CompilationUnit compilationUnit;

    @Override
    public void setCompilationUnit(CompilationUnit compilationUnit) {
        this.compilationUnit = compilationUnit;
    }

    @Override
    public void visit(ASTNode[] nodes, SourceUnit source) {
        init(nodes, source);
        ClassNode owner = (ClassNode) nodes[1];
        ClassNode parent = owner.getSuperClass();
        if (!parent.getAnnotations(make(Canvas.class)).isEmpty()
                || parent.getDeclaredConstructors().stream().anyMatch(ctor -> annotation(ctor, CanvasConstructor.class) != null)) {
            addError("Canvas inheritance is not supported", owner);
            return;
        }
        var canvas = (AnnotationNode) nodes[0];
        String defaultDonor = null;
        if (canvas.getMember("from") != null) {
            Expression selection = selectorExpression(canvas, "from");
            if (selection == null) return;
            if (!(selection instanceof VariableExpression variable)
                    || owner.getDeclaredField(variable.getName()) == null
                    || annotation(owner.getDeclaredField(variable.getName()), Donor.class) == null) {
                addError("Canvas from requires a declared donor reference", selection);
                return;
            }
            defaultDonor = variable.getName();
        }
        if (!owner.getDeclaredConstructors().isEmpty()) {
            addError("The projection spike supplies the constructor.", owner);
            return;
        }

        Map<String, Parameter> donors = new LinkedHashMap<>();
        Map<FieldNode, AnnotationNode> selectors = new LinkedHashMap<>();
        Map<FieldNode, AnnotationNode> forwarders = new LinkedHashMap<>();
        Set<FieldNode> hookSlots = new LinkedHashSet<>();
        Set<FieldNode> initialized = new LinkedHashSet<>();
        BlockStatement body = new BlockStatement();
        for (FieldNode field : owner.getFields()) {
            AnnotationNode donor = annotation(field, Donor.class);
            AnnotationNode take = annotation(field, Take.class);
            AnnotationNode from = annotation(field, From.class);
            AnnotationNode project = annotation(field, Project.class);
            if (project == null) project = annotation(field, ProjectValues.class);
            AnnotationNode forward = annotation(field, Forward.class);
            if (forward == null) forward = annotation(field, Wrap.class);
            boolean hookSlot = annotation(field, HookSlot.class) != null;
            boolean local = annotation(field, Local.class) != null;
            if (local) continue;
            if (defaultDonor != null && from == null && donor == null && take == null && !hookSlot
                    && field.getOwner().equals(owner) && !Modifier.isStatic(field.getModifiers())
                    && (owner.getProperty(field.getName()) != null || annotation(field, Wrap.class) != null)
                    && annotation(field, Forward.class) == null && annotation(field, ProjectValues.class) == null) {
                from = implicitSelector(defaultDonor, field);
                field.addAnnotation(from);
            }
            if (forward != null) {
                forwarders.put(field, forward);
                continue;
            }
            if (donor == null && take == null && from == null && project == null && !hookSlot) continue;
            if (field.isDynamicTyped() || field.hasInitialExpression()) {
                addError("A projection slot needs an explicit type and no initializer.", field);
                continue;
            }

            // Groovy generates accessors from PropertyNode modifiers.
            field.setModifiers(field.getModifiers() | Modifier.FINAL);
            var property = owner.getProperty(field.getName());
            if (property != null) {
                property.setModifiers(property.getModifiers() | Modifier.FINAL);
            }
            if (donor != null) {
                Parameter parameter = new Parameter(field.getOriginType(), field.getName());
                copyDonorMetadata(field, parameter);
                donors.put(field.getName(), parameter);
                body.addStatement(assignS(fieldX(field), varX(parameter)));
                initialized.add(field);
            } else if (hookSlot) {
                hookSlots.add(field);
            } else {
                selectors.put(field, from != null ? from : take != null ? take : project);
            }
        }
        if (donors.isEmpty()) {
            addError("The projection spike requires at least one @Donor.", owner);
            return;
        }

        List<BinaryExpression> assignments = new ArrayList<>();
        List<Runnable> lateChecks = new ArrayList<>();
        var closureSelectors = new ArrayList<Expression>();
        selectors.forEach((field, selector) -> {
            Expression authored = selectorExpression(selector);
            if (authored == null) return;
            if (selector.getClassNode().equals(make(From.class))) {
                Expression value = lowerFrom(source, field, authored, donors, closureSelectors, lateChecks);
                if (value != null) {
                    field.getAnnotations().remove(selector);
                    var assignment = addAssignment(field, value, body, initialized);
                    if (Boolean.TRUE.equals(value.getNodeMetaData(Project.class))) assignments.add(assignment);
                }
                return;
            }
            boolean project = !selector.getClassNode().equals(make(Take.class));
            boolean values = selector.getClassNode().equals(make(ProjectValues.class))
                    || selector.getMember("values") instanceof ConstantExpression flag && Boolean.TRUE.equals(flag.getValue());
            Expression mappingMember = selector.getMember("each");
            if ((values || mappingMember != null) && !field.getOriginType().equals(make(List.class))
                    && !field.getOriginType().equals(make(Map.class))) {
                addError("Value projection and each require a List<E> or Map<K,V> target",
                        mappingMember == null ? selector : mappingMember);
                return;
            }
            if (mappingMember != null && !values) {
                addError("Project each requires values = true", mappingMember);
                return;
            }
            if (values && selector.getMember("with") != null) {
                addError("Value projection cannot use child context with", selector.getMember("with"));
                return;
            }
            Expression value = ComputedSelector.bind(source, authored, donors, values);
            if (value == null) return;
            field.getAnnotations().remove(selector);
            Expression selected = value;
            Class<?> container = project ? containerKind(field.getType()) : null;
            if (project && container == null && implementsInterfaceOrIsSubclassOf(field.getType(), make(Collection.class))) {
                addError("Collection projection target must be List<E>, Set<E> or Map<K,V>", selected);
                return;
            }
            if (values) {
                value = lowerValues(source, field, selected, mappingMember, container, closureSelectors, lateChecks);
                if (value == null) return;
            } else if (project) {
                value = lowerConstruction(source, field, selected, selector, container, donors, lateChecks);
                if (value == null) return;
            }

            var assignment = addAssignment(field, value, body, initialized);
            if (container == null) assignments.add(assignment);
        });
        ConstructionHook.append(source, owner, body, hookSlots, initialized, assignments);
        var constructor = owner.addConstructor(
                Modifier.PUBLIC, donors.values().toArray(Parameter[]::new), ClassNode.EMPTY_ARRAY, body);
        constructor.addAnnotation(new AnnotationNode(make(CanvasConstructor.class)));

        if (!closureSelectors.isEmpty()) {
            var scopes = new VariableScopeVisitor(source);
            scopes.prepareVisit(owner);
            scopes.visitConstructor(constructor);
            var guard = new ClosureSelectorGuard(source);
            closureSelectors.forEach(expression -> expression.visit(guard));
        }
        // Register checking for this generated constructor at instruction selection.
        typeCheck(owner, constructor);
        forwarders.forEach((field, selector) -> lowerForward(
                source, owner, field, selector, donors, lateChecks));
        // Consume Groovy's inferred types after both local and author-supplied checking.
        compilationUnit.addNewPhaseOperation(candidate -> {
            if (candidate == source) {
                ProjectionTypeCheck.verify(source, assignments);
                lateChecks.forEach(Runnable::run);
            }
        }, CompilePhase.INSTRUCTION_SELECTION.getPhaseNumber());
    }

    private AnnotationNode implicitSelector(String donor, FieldNode field) {
        var property = propX(varX(donor), field.getName());
        property.setSourcePosition(field);
        property.getProperty().setSourcePosition(field);
        var body = new BlockStatement();
        body.addStatement(new ExpressionStatement(property));
        var closure = new ClosureExpression(Parameter.EMPTY_ARRAY, body);
        closure.setSourcePosition(field);
        var selector = new AnnotationNode(make(From.class));
        selector.setSourcePosition(field);
        selector.setMember("value", closure);
        return selector;
    }

    private BinaryExpression addAssignment(FieldNode field, Expression value, BlockStatement body, Set<FieldNode> initialized) {
        var operation = new BinaryExpression(fieldX(field), Token.newSymbol(Types.ASSIGN, -1, -1), value);
        operation.setSourcePosition(value);
        var assignment = new ExpressionStatement(operation);
        assignment.setSourcePosition(value);
        body.addStatement(assignment);
        initialized.add(field);
        return operation;
    }

    private Expression lowerFrom(SourceUnit source, FieldNode field, Expression authored, Map<String, Parameter> donors,
                                 List<Expression> closureSelectors, List<Runnable> lateChecks) {
        Expression selected = ComputedSelector.bind(source, authored, donors, true);
        if (selected == null) return null;
        closureSelectors.add(selected);

        AnnotationNode project = annotation(field, Project.class);
        ClassNode target = field.getOriginType();
        if (project == null) {
            lateChecks.add(() -> ProjectionTypeCheck.requireAssignable(source, selected, target));
            return selected;
        }
        field.getAnnotations().remove(project);
        if (project.getMember("values") != null || project.getMember("each") != null) {
            addError("From and Project use the Project operation, without values or each", project);
            return null;
        }
        Expression operation = project.getMember("value");
        Class<?> shape = containerKind(target);
        if (operation == null || operation instanceof ClassExpression marker && marker.getType().equals(make(Project.Unset.class))) {
            return lowerConstruction(source, field, selected, project, shape, donors, lateChecks);
        }
        if (!(operation instanceof ClosureExpression mapper) || project.getMember("with") != null) {
            addError("Project requires an operation closure or inferred child construction with context", project);
            return null;
        }
        var mode = ProjectOperation.resolve(source, compilationUnit, field.getOwner(), selected, donors.values().toArray(Parameter[]::new), mapper);
        if (mode == null) return null;
        closureSelectors.add(mapper);
        Expression applied;
        if (mode == ProjectOperation.Mode.APPLY) {
            boolean typed = mapper.isParameterSpecified() && !mapper.getParameters()[0].isDynamicTyped();
            applied = callX(classX(ProjectionApply.class), typed ? "applyTyped" : "apply", args(selected, mapper));
        } else if (mode == ProjectOperation.Mode.LIST_ELEMENT && target.equals(make(List.class))) {
            var mapped = callX(selected, "collect", args(mapper));
            mapped.setSourcePosition(mapper);
            applied = callX(classX(ProjectionLists.class), "snapshot", args(mapped));
        } else if (mode != ProjectOperation.Mode.LIST_ELEMENT && target.equals(make(Map.class))) {
            var types = target.getGenericsTypes();
            if (types == null || types.length != 2 || types[0].isWildcard() || types[0].isPlaceholder()) {
                addError("Project Map operations require a concrete target key type", project);
                return null;
            }
            var operationName = switch (mode) {
                case MAP_KEY_VALUE -> "mapKeyValue";
                case MAP_ENTRY -> "mapEntries";
                default -> "mapValues";
            };
            var label = constX(field.getOwner().getName() + "." + field.getName());
            applied = callX(classX(ProjectionMaps.class), operationName, args(selected, label, classX(types[0].getType()), mapper));
        } else {
            addError("Project element mode requires a List result for a List source or a Map result for a Map source", project);
            return null;
        }
        applied.setSourcePosition(operation);
        lateChecks.add(() -> ProjectionTypeCheck.requireAssignable(source, applied, target));
        return applied;
    }

    private Expression lowerConstruction(SourceUnit source, FieldNode field, Expression selected, AnnotationNode selector,
                                         Class<?> shape, Map<String, Parameter> donors, List<Runnable> lateChecks) {
        Expression context = null;
        if (selector.getMember("with") != null) {
            if (shape == null) {
                addError("Project with is only supported for collection projection", selector.getMember("with"));
                return null;
            }
            Expression authoredContext = selectorExpression(selector, "with");
            if (authoredContext == null) return null;
            context = ComputedSelector.bind(source, authoredContext, donors);
            if (context == null) return null;
        }
        Expression value = shape == null ? lowerChild(field.getOriginType(), selected)
                : lowerContainer(source, field, selected, context, shape, lateChecks);
        if (value != null) value.setSourcePosition(selected);
        return value;
    }

    private void lowerForward(SourceUnit source, ClassNode owner, FieldNode marker, AnnotationNode selector,
                              Map<String, Parameter> donors, List<Runnable> lateChecks) {
        if (!Modifier.isPrivate(marker.getModifiers()) || owner.getProperty(marker.getName()) != null
                || marker.isDynamicTyped() || marker.hasInitialExpression()
                || !ProjectionTypeCheck.concreteReference(marker.getOriginType())) {
            addError("A forwarding declaration needs a private, typed reference field without an initializer", marker);
            return;
        }
        AnnotationNode selection = selector.getClassNode().equals(make(Wrap.class)) ? annotation(marker, From.class) : selector;
        if (selection == null) {
            addError("Wrap requires a From selector", selector);
            return;
        }
        Expression authored = selectorExpression(selection);
        if (authored == null) return;
        Expression path = bindDonorPath(authored, name -> donors.containsKey(name)
                ? fieldX(owner.getDeclaredField(name)) : null);
        if (path == null) return;
        String lookup = "$forward$" + marker.getName();
        if (!owner.getMethods(lookup).isEmpty()) {
            addError("Forwarding lookup conflicts with " + lookup, selector);
            return;
        }

        owner.removeField(marker.getName());
        var receiver = owner.addMethod(lookup, Modifier.PRIVATE, marker.getOriginType(),
                Parameter.EMPTY_ARRAY, ClassNode.EMPTY_ARRAY, returnS(path));
        receiver.setSourcePosition(selector);
        typeCheck(owner, receiver);
        lateChecks.add(() -> ProjectionTypeCheck.requireAssignable(source, path, receiver.getReturnType()));
        WrapDelegateAdapter.addForwarders(source, owner, receiver, selector);
    }

    private void typeCheck(ClassNode owner, MethodNode method) {
        var checked = new AnnotationNode(make(TypeChecked.class));
        method.addAnnotation(checked);
        owner.addTransform(StaticTypesTransformation.class, checked);
    }

    private Class<?> containerKind(ClassNode type) {
        for (Class<?> container : List.of(List.class, Set.class, Map.class)) {
            if (implementsInterfaceOrIsSubclassOf(type, make(container))) return container;
        }
        return null;
    }

    private Expression lowerValues(SourceUnit source, FieldNode field, Expression selected, Expression mappingMember,
                                   Class<?> shape, List<Expression> closureSelectors, List<Runnable> lateChecks) {
        boolean map = shape == Map.class;
        ClassNode[] types = ProjectionTypeCheck.containerArguments(field.getOriginType(), map ? 2 : 1);
        if (types == null) {
            addError(ProjectionTypeCheck.containerShape(shape, "target"), selected);
            return null;
        }
        Expression mapper = mappingMember;
        if (mapper == null || mapper instanceof ClassExpression marker && marker.getType().equals(make(Project.Unset.class))) {
            var element = new Parameter(dynamicType(), "$projectionValue");
            mapper = new ClosureExpression(new Parameter[]{element}, returnS(varX(element)));
            mapper.setSourcePosition(selected);
        } else if (mapper instanceof ClosureExpression) {
            closureSelectors.add(mapper);
        } else {
            addError("Project each requires a mapper closure", mapper);
            return null;
        }
        closureSelectors.add(selected);
        Expression mapped;
        if (map) {
            var label = constX(field.getOwner().getName() + "." + field.getName());
            mapped = callX(classX(ProjectionMaps.class), "mapValues", args(selected, label, classX(types[0]), mapper));
            lateChecks.add(() -> ProjectionTypeCheck.verifyMap(source, selected, types[0], make(Object.class)));
        } else {
            mapped = callX(selected, "collect", args(mapper));
            lateChecks.add(() -> ProjectionTypeCheck.verifyElements(source, selected, List.class, make(Object.class)));
        }
        mapped.setSourcePosition(mapper);
        lateChecks.add(() -> ProjectionTypeCheck.requireAssignable(source, mapped, field.getOriginType()));
        Expression result = map ? mapped : callX(classX(ProjectionLists.class), "snapshot", args(mapped));
        result.setSourcePosition(mapped);
        return result;
    }

    private Expression lowerContainer(SourceUnit source, FieldNode field, Expression selected, Expression context,
                                      Class<?> container, List<Runnable> lateChecks) {
        String kind = container.getSimpleName();
        boolean map = container == Map.class;
        ClassNode[] types = field.getOriginType().equals(make(container))
                ? ProjectionTypeCheck.containerArguments(field.getOriginType(), map ? 2 : 1)
                : null;
        if (types == null) {
            addError(ProjectionTypeCheck.containerShape(container, "target"), selected);
            return null;
        }
        ClassNode child = types[types.length - 1];
        String role = kind + " projection element";
        List<ClassNode> donors = childDonors(child, selected, role);
        if (donors.isEmpty()) return null;
        List<Expression> shared = collectionContext(context, donors.size() - 1, selected);
        if (shared == null) return null;
        ClassNode donorType = donors.getFirst();
        if (!ProjectionTypeCheck.concreteReference(donorType)) {
            addError(kind + " projection element donor must have a concrete reference type", selected);
            return null;
        }

        var element = new Parameter(donorType, "$projectionElement");
        var factoryParameters = new ArrayList<Parameter>();
        var childArguments = new ArrayList<Expression>();
        childArguments.add(varX(element));
        for (int i = 0; i < shared.size(); i++) {
            var type = donors.get(i + 1);
            var value = shared.get(i);
            lateChecks.add(() -> ProjectionTypeCheck.requireAssignable(source, value, type));
            var parameter = new Parameter(type, "$projectionContext" + i);
            factoryParameters.add(parameter);
            childArguments.add(varX(parameter));
        }
        factoryParameters.add(element);
        var childCall = ctorX(child, args(childArguments));
        childCall.setSourcePosition(selected);
        var closure = new ClosureExpression(factoryParameters.toArray(Parameter[]::new), returnS(childCall));
        closure.setSourcePosition(selected);
        closure.setVariableScope(new VariableScope());
        Expression factory = shared.isEmpty() ? closure
                : callX(closure, "curry", args(new ArrayExpression(make(Object.class), shared)));
        var label = constX(field.getOwner().getName() + "." + field.getName());
        if (map) {
            ClassNode key = types[0];
            lateChecks.add(() -> ProjectionTypeCheck.verifyMap(source, selected, key, donorType));
            return callX(classX(ProjectionMaps.class), "project", args(
                    selected, label, classX(key), classX(donorType), factory));
        }
        lateChecks.add(() -> ProjectionTypeCheck.verifyElements(source, selected, container, donorType));
        Class<?> helper = container == Set.class ? ProjectionSets.class : ProjectionLists.class;
        return callX(classX(helper), "project", args(selected, label, classX(donorType), factory));
    }

    private List<Expression> collectionContext(Expression context, int required, Expression selection) {
        if (context == null && required == 0) return List.of();
        if (required > 0 && context instanceof ListExpression list && list.getExpressions().size() == required
                && list.getExpressions().stream().noneMatch(SpreadExpression.class::isInstance)) {
            return list.getExpressions();
        }
        addError(required == 0 ? "Single-donor collection projection does not use with"
                : "Collection projection with requires an explicit list of " + required + " shared donor arguments",
                context == null ? selection : context);
        return null;
    }

    private Expression lowerChild(ClassNode child, Expression selected) {
        List<ClassNode> donors = childDonors(child, selected, "Child projection");
        if (donors.isEmpty()) return null;
        List<Expression> arguments;
        if (donors.size() == 1) {
            arguments = List.of(selected);
        } else if (selected instanceof ListExpression list && list.getExpressions().size() == donors.size()
                && list.getExpressions().stream().noneMatch(SpreadExpression.class::isInstance)) {
            arguments = list.getExpressions();
        } else {
            addError("Child projection requires an explicit list of " + donors.size() + " donor arguments", selected);
            return null;
        }
        var call = ctorX(child, args(arguments));
        call.putNodeMetaData(Project.class, Boolean.TRUE);
        return call;
    }

    private List<ClassNode> childDonors(ClassNode child, Expression selected, String role) {
        if (child.isAbstract()) {
            addError(role + " must be a concrete projection class", selected);
            return List.of();
        }
        if (child.redirect().isPrimaryClassNode()) {
            if (annotation(child, Canvas.class) == null) {
                addError(role + " must be a concrete @Canvas class", selected);
                return List.of();
            }
            // The producer transform may not have generated the constructor yet.
            List<ClassNode> donors = child.getFields().stream()
                    .filter(field -> field.getOwner().equals(child) && annotation(field, Donor.class) != null)
                    .map(FieldNode::getOriginType)
                    .toList();
            if (donors.isEmpty()) addError(role + " must declare at least one @Donor", selected);
            return donors;
        }

        var constructors = child.getDeclaredConstructors();
        if (constructors.size() != 1 || !constructors.getFirst().isPublic()
                || constructors.getFirst().getParameters().length == 0
                || annotation(constructors.getFirst(), CanvasConstructor.class) == null) {
            addError(role + " requires a single public @CanvasConstructor with donor parameters", selected);
            return List.of();
        }
        return Arrays.stream(constructors.getFirst().getParameters()).map(Parameter::getOriginType).toList();
    }

    private Expression selectorExpression(AnnotationNode selector) {
        return selectorExpression(selector, "value");
    }

    private Expression selectorExpression(AnnotationNode selector, String member) {
        if (selector.getMember(member) instanceof ClosureExpression closure
                && !closure.isParameterSpecified()
                && closure.getCode() instanceof BlockStatement block
                && block.getStatements().size() == 1
                && block.getStatements().getFirst() instanceof ExpressionStatement statement) {
            return statement.getExpression();
        }
        addError("Expected a selector closure with one expression and no parameters.", selector);
        return null;
    }

    private Expression bindDonorPath(Expression expression, Function<String, Expression> bindRoot) {
        if (expression instanceof VariableExpression variable) {
            Expression bound = bindRoot.apply(variable.getName());
            if (bound != null) {
                bound.setSourcePosition(variable);
                return requireReceiver(bound, "root donor '" + variable.getName() + "'");
            }
        }
        if (expression instanceof PropertyExpression property
                && property.getProperty() instanceof ConstantExpression
                && !property.isSafe() && !property.isSpreadSafe()) {
            Expression receiver = bindDonorPath(property.getObjectExpression(), bindRoot);
            if (receiver == null) return null;
            property.setObjectExpression(receiver);
            return requireReceiver(property, "path segment " + property.getPropertyAsString());
        }
        addError("Expected a path rooted in the declared donor.", expression);
        return null;
    }

    private Expression requireReceiver(Expression value, String step) {
        Expression guarded = callX(classX(ProjectionForwarding.class), "requireReceiver", args(value, constX(step)));
        guarded.setSourcePosition(value);
        return guarded;
    }

    private void copyDonorMetadata(FieldNode field, Parameter parameter) {
        for (var original : field.getAnnotations()) {
            ClassNode type = original.getClassNode();
            if (annotation(type, CopyToDonorParameter.class) == null) continue;
            var retention = annotation(type, Retention.class);
            if (retention == null || !(retention.getMember("value") instanceof PropertyExpression policy)
                    || !"RUNTIME".equals(policy.getPropertyAsString())) {
                addError("Copied donor parameter metadata requires RUNTIME retention", original);
                continue;
            }
            var copy = new AnnotationNode(type);
            copy.setSourcePosition(original);
            original.getMembers().forEach(copy::setMember);
            parameter.addAnnotation(copy);
        }
    }

    private AnnotationNode annotation(AnnotatedNode node, Class<? extends Annotation> type) {
        var annotations = node.getAnnotations(make(type));
        return annotations.isEmpty() ? null : annotations.getFirst();
    }
}
