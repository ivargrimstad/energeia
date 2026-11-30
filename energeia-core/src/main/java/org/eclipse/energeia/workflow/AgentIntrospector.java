/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia.workflow;

import jakarta.ai.agent.Action;
import jakarta.ai.agent.Agent;
import jakarta.ai.agent.Decision;
import jakarta.ai.agent.LargeLanguageModel;
import jakarta.ai.agent.HandleException;
import jakarta.ai.agent.Outcome;
import jakarta.ai.agent.Trigger;
import jakarta.annotation.Priority;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.ObservesAsync;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.energeia.workflow.PhaseMethod.Phase;

/**
 * Builds an {@link AgentModel} from an agent class and checks the structural rules the
 * specification makes deployment errors.
 */
public final class AgentIntrospector {

    private static final List<Class<? extends Annotation>> PHASE_ANNOTATIONS =
            List.of(Trigger.class, Decision.class, Action.class, Outcome.class, HandleException.class);

    /**
     * The outcome of introspecting an agent class.
     *
     * @param model the model, {@code null} if there were errors
     * @param errors the deployment errors found, empty if none
     */
    public record Result(AgentModel model, List<String> errors) {}

    private AgentIntrospector() {}

    public static Result introspect(Class<?> agentClass) {
        List<String> errors = new ArrayList<>();
        List<Method> methods = phaseCandidates(agentClass);

        ClassFileCache classFiles = new ClassFileCache();
        List<PhaseMethod> triggers = new ArrayList<>();
        List<PhaseMethod> steps = new ArrayList<>();
        List<PhaseMethod> outcomes = new ArrayList<>();
        List<PhaseMethod> handlers = new ArrayList<>();
        List<Method> generalObservers = new ArrayList<>();

        int position = 0;
        for (Method method : methods) {
            position++;
            List<Class<? extends Annotation>> declared = PHASE_ANNOTATIONS.stream()
                    .filter(method::isAnnotationPresent)
                    .toList();
            if (declared.isEmpty()) {
                if (observesAnEvent(method)) {
                    generalObservers.add(method);
                }
                continue;
            }
            if (declared.size() > 1) {
                errors.add(describe(method) + " declares more than one of "
                        + declared.stream().map(a -> "@" + a.getSimpleName()).toList()
                        + "; a method may participate in only one workflow phase");
                continue;
            }
            if (Modifier.isStatic(method.getModifiers()) || Modifier.isPrivate(method.getModifiers())) {
                errors.add(describe(method) + " is a phase method and must be neither static nor private");
                continue;
            }

            Class<? extends Annotation> annotation = declared.get(0);
            ClassFileMethods classFile = classFiles.of(method.getDeclaringClass());
            if (annotation == Trigger.class) {
                triggers.add(new PhaseMethod(Phase.TRIGGER, method, 0, false, position));
            } else if (annotation == Outcome.class) {
                outcomes.add(new PhaseMethod(Phase.OUTCOME, method, 0, false, position));
            } else if (annotation == HandleException.class) {
                handlers.add(new PhaseMethod(Phase.ON_EXCEPTION, method, 0, false, position));
            } else {
                steps.add(step(method, annotation, classFile, position));
            }
        }

        Agent agent = agentClass.getAnnotation(Agent.class);
        String name = agent == null || agent.name().isEmpty() ? defaultName(agentClass) : agent.name();
        String description = agent == null ? "" : agent.description();

        PhaseMethod trigger = null;
        List<Integer> eventCandidates = List.of();
        if (triggers.size() != 1) {
            errors.add(agentClass.getName() + " must declare exactly one @Trigger method, but declares "
                    + triggers.size());
        } else {
            trigger = triggers.get(0);
            eventCandidates = eventParameter(trigger, errors);
        }

        if (outcomes.size() > 1) {
            errors.add(agentClass.getName() + " declares " + outcomes.size()
                    + " @Outcome methods; at most one is allowed");
        }
        for (PhaseMethod outcome : outcomes) {
            if (outcome.returnsValue()) {
                errors.add(outcome + " must return void");
            }
        }
        for (PhaseMethod handler : handlers) {
            Class<?>[] parameters = handler.method().getParameterTypes();
            if (handler.returnsValue()) {
                errors.add(handler + " must return void");
            }
            if (parameters.length == 0 || !Throwable.class.isAssignableFrom(parameters[0])) {
                errors.add(handler + " must declare the handled exception type as its first parameter");
            }
        }

        orderSteps(agentClass, steps, errors);

        if (!errors.isEmpty()) {
            return new Result(null, errors);
        }
        AgentModel model = new AgentModel(
                agentClass,
                name,
                description,
                trigger,
                steps,
                outcomes.isEmpty() ? null : outcomes.get(0),
                handlers,
                generalObservers,
                eventCandidates);
        return new Result(model, List.of());
    }

    /**
     * The default agent name: the simple class name with its first character in lower case.
     */
    public static String defaultName(Class<?> agentClass) {
        String simple = agentClass.getSimpleName();
        if (simple.isEmpty()) {
            simple = agentClass.getName().substring(agentClass.getName().lastIndexOf('.') + 1);
        }
        return Character.toLowerCase(simple.charAt(0)) + simple.substring(1);
    }

    /**
     * All methods of the class and its superclasses that can take part in the workflow, superclass
     * methods first, each class's methods in declaration order. A method overridden in a subclass
     * is represented by the override only, so an unannotated override removes the phase.
     */
    static List<Method> phaseCandidates(Class<?> agentClass) {
        List<Class<?>> hierarchy = new ArrayList<>();
        for (Class<?> c = agentClass; c != null && c != Object.class; c = c.getSuperclass()) {
            hierarchy.add(c);
        }
        Set<String> overridden = new HashSet<>();
        List<List<Method>> perClass = new ArrayList<>();
        for (Class<?> c : hierarchy) {
            List<Method> declared = new ArrayList<>();
            for (Method method : declaredInOrder(c)) {
                if (method.isBridge() || method.isSynthetic()) {
                    continue;
                }
                String signature = method.getName() + Arrays.toString(method.getParameterTypes());
                boolean inheritable = !Modifier.isPrivate(method.getModifiers())
                        && !Modifier.isStatic(method.getModifiers());
                if (inheritable && overridden.contains(signature)) {
                    continue;
                }
                declared.add(method);
                if (inheritable) {
                    overridden.add(signature);
                }
            }
            perClass.add(declared);
        }
        Collections.reverse(perClass);
        List<Method> result = new ArrayList<>();
        perClass.forEach(result::addAll);
        return result;
    }

    private static List<Method> declaredInOrder(Class<?> c) {
        List<Method> methods = new ArrayList<>(Arrays.asList(c.getDeclaredMethods()));
        ClassFileMethods classFile = ClassFileMethods.of(c);
        if (classFile != null) {
            methods.sort(Comparator.comparingInt(classFile::declarationIndex));
        }
        return methods;
    }

    private static PhaseMethod step(
            Method method, Class<? extends Annotation> annotation, ClassFileMethods classFile, int position) {
        Phase phase = annotation == Decision.class ? Phase.DECISION : Phase.ACTION;
        int order = annotation == Decision.class
                ? method.getAnnotation(Decision.class).order()
                : method.getAnnotation(Action.class).order();
        boolean orderExplicit = classFile != null ? classFile.isExplicit(method, annotation, "order") : order != 0;
        Priority priority = method.getAnnotation(Priority.class);
        if (priority != null) {
            return new PhaseMethod(phase, method, priority.value(), true, position);
        }
        return new PhaseMethod(phase, method, order, orderExplicit, position);
    }

    /**
     * Applies the execution order rules: {@code @Priority}, then {@code order}, then declaration
     * order when no step is explicitly ordered. Mixing ordered and unordered steps is an error.
     */
    private static void orderSteps(Class<?> agentClass, List<PhaseMethod> steps, List<String> errors) {
        List<PhaseMethod> ordered =
                steps.stream().filter(PhaseMethod::explicitlyOrdered).toList();
        if (ordered.isEmpty()) {
            steps.sort(Comparator.comparingInt(PhaseMethod::declarationIndex));
            return;
        }
        if (ordered.size() != steps.size()) {
            List<String> unordered = steps.stream()
                    .filter(s -> !s.explicitlyOrdered())
                    .map(s -> s.method().getName())
                    .toList();
            errors.add(agentClass.getName() + " mixes explicitly ordered and unordered @Action/@Decision methods; "
                    + "declare @Priority or order on " + unordered + " as well");
            return;
        }
        steps.sort(Comparator.comparingInt(PhaseMethod::sortKey).thenComparingInt(PhaseMethod::declarationIndex));
    }

    /**
     * Finds the trigger's event parameter. A parameter annotated {@code @Observes} or
     * {@code @ObservesAsync} is the event; otherwise it is the only parameter that is not a
     * {@code LargeLanguageModel}. If there are several such parameters, the candidates are returned
     * so the extension can exclude those CDI can inject.
     */
    private static List<Integer> eventParameter(PhaseMethod trigger, List<String> errors) {
        Parameter[] parameters = trigger.method().getParameters();
        List<Integer> observed = new ArrayList<>();
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < parameters.length; i++) {
            if (parameters[i].isAnnotationPresent(Observes.class)
                    || parameters[i].isAnnotationPresent(ObservesAsync.class)) {
                observed.add(i);
            }
            if (parameters[i].getType() != LargeLanguageModel.class) {
                candidates.add(i);
            }
        }
        if (observed.size() > 1) {
            errors.add(trigger + " declares more than one @Observes parameter");
            return List.of();
        }
        if (observed.size() == 1) {
            trigger.eventIndex(observed.get(0));
            return List.of();
        }
        if (candidates.isEmpty()) {
            errors.add(trigger + " must declare exactly one event parameter");
            return List.of();
        }
        if (candidates.size() == 1) {
            trigger.eventIndex(candidates.get(0));
            return List.of();
        }
        return candidates;
    }

    private static boolean observesAnEvent(Method method) {
        for (Parameter parameter : method.getParameters()) {
            if (parameter.isAnnotationPresent(Observes.class) || parameter.isAnnotationPresent(ObservesAsync.class)) {
                return true;
            }
        }
        return false;
    }

    private static String describe(Method method) {
        return method.getDeclaringClass().getName() + "." + method.getName();
    }

    /** Reads each class file at most once per introspection. */
    private static final class ClassFileCache {
        private Class<?> lastClass;
        private ClassFileMethods last;

        ClassFileMethods of(Class<?> c) {
            if (c != lastClass) {
                lastClass = c;
                last = ClassFileMethods.of(c);
            }
            return last;
        }
    }
}
