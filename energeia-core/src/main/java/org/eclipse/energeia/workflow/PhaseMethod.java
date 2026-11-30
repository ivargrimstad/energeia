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

import jakarta.validation.Constraint;
import jakarta.validation.Valid;

import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;

/**
 * A method that takes part in a workflow, as one of the phases defined by the specification.
 */
public final class PhaseMethod {

    /** The workflow phase a method participates in. */
    public enum Phase {
        TRIGGER,
        DECISION,
        ACTION,
        OUTCOME,
        ON_EXCEPTION
    }

    private final Phase phase;
    private final Method method;
    private final int sortKey;
    private final boolean explicitlyOrdered;
    private final int declarationIndex;
    private final boolean validated;
    private int eventIndex = -1;

    PhaseMethod(Phase phase, Method method, int sortKey, boolean explicitlyOrdered, int declarationIndex) {
        this.phase = phase;
        this.method = method;
        this.sortKey = sortKey;
        this.explicitlyOrdered = explicitlyOrdered;
        this.declarationIndex = declarationIndex;
        this.validated = declaresConstraints(method);
        try {
            method.setAccessible(true);
        } catch (RuntimeException e) {
            // Inaccessible methods surface as IllegalAccessException on invocation.
        }
    }

    public Phase phase() {
        return phase;
    }

    public Method method() {
        return method;
    }

    int sortKey() {
        return sortKey;
    }

    boolean explicitlyOrdered() {
        return explicitlyOrdered;
    }

    int declarationIndex() {
        return declarationIndex;
    }

    /**
     * @return whether any parameter declares a Jakarta Validation constraint or {@code @Valid}
     */
    boolean validated() {
        return validated;
    }

    /**
     * @return for the trigger, the index of the parameter that receives the triggering event
     */
    public int eventIndex() {
        return eventIndex;
    }

    public void eventIndex(int eventIndex) {
        this.eventIndex = eventIndex;
    }

    boolean returnsValue() {
        return method.getReturnType() != void.class;
    }

    /**
     * Invokes the method on the agent's contextual reference, so interceptors and decorators apply,
     * and rethrows what the method threw rather than the reflective wrapper.
     */
    Object invoke(Object target, Object[] args) throws Exception {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception exception) {
                throw exception;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw e;
        }
    }

    @Override
    public String toString() {
        return "@" + phaseAnnotationName() + " " + method.getDeclaringClass().getName() + "." + method.getName();
    }

    private String phaseAnnotationName() {
        return switch (phase) {
            case TRIGGER -> "Trigger";
            case DECISION -> "Decision";
            case ACTION -> "Action";
            case OUTCOME -> "Outcome";
            case ON_EXCEPTION -> "HandleException";
        };
    }

    private static boolean declaresConstraints(Method method) {
        try {
            for (Parameter parameter : method.getParameters()) {
                for (Annotation annotation : parameter.getAnnotations()) {
                    Class<? extends Annotation> type = annotation.annotationType();
                    if (type == Valid.class || type.isAnnotationPresent(Constraint.class) || isConstraintList(type)) {
                        return true;
                    }
                }
            }
            return false;
        } catch (NoClassDefFoundError e) {
            java.util.logging.Logger.getLogger(PhaseMethod.class.getName()).warning(
                    "Jakarta Validation is not available; parameters of " + method + " are not validated: " + e);
            return false;
        }
    }

    /** Repeated constraints are wrapped in a container annotation such as {@code @NotNull.List}. */
    private static boolean isConstraintList(Class<? extends Annotation> type) {
        try {
            Method value = type.getDeclaredMethod("value");
            Class<?> returned = value.getReturnType();
            return returned.isArray()
                    && returned.getComponentType().isAnnotation()
                    && returned.getComponentType().isAnnotationPresent(Constraint.class);
        } catch (NoSuchMethodException e) {
            return false;
        }
    }
}
