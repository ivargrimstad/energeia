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

import jakarta.enterprise.context.spi.CreationalContext;
import jakarta.enterprise.inject.UnsatisfiedResolutionException;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;

import java.lang.annotation.Annotation;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.energeia.workflow.PhaseMethod.Phase;

/**
 * Resolves the arguments of a phase method by the specification's resolution order: the triggering
 * event, the most recent earlier result of a matching type, the {@code LargeLanguageModel}, the
 * exception (first parameter of {@code @HandleException} methods), and finally CDI injection.
 */
final class ParameterResolver {

    private final BeanManager beanManager;
    private final Map<Parameter, Bean<?>> beans = new ConcurrentHashMap<>();

    ParameterResolver(BeanManager beanManager) {
        this.beanManager = beanManager;
    }

    Object[] resolve(Workflow workflow, PhaseMethod phase, Throwable exception, CreationalContext<?> context) {
        Parameter[] parameters = phase.method().getParameters();
        Object[] arguments = new Object[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            if (phase.phase() == Phase.TRIGGER && i == phase.eventIndex()) {
                arguments[i] = workflow.event();
            } else if (phase.phase() == Phase.ON_EXCEPTION && i == 0) {
                arguments[i] = exception;
            } else {
                arguments[i] = resolve(workflow, phase, parameters[i], context);
            }
        }
        return arguments;
    }

    private Object resolve(Workflow workflow, PhaseMethod phase, Parameter parameter, CreationalContext<?> context) {
        Class<?> type = box(parameter.getType());
        Object event = workflow.event();
        if (event != null && type.isInstance(event)) {
            return event;
        }
        Object result = workflow.latestResult(type);
        if (result != null) {
            return result;
        }
        // The LargeLanguageModel is a CDI bean provided by Energeia, so it and every other bean
        // resolve through the BeanManager, honouring the parameter's qualifiers.
        return inject(phase, parameter, context);
    }

    private Object inject(PhaseMethod phase, Parameter parameter, CreationalContext<?> context) {
        Bean<?> bean = beans.computeIfAbsent(parameter, p -> {
            Annotation[] qualifiers = qualifiers(p);
            Bean<?> resolved = beanManager.resolve(beanManager.getBeans(p.getParameterizedType(), qualifiers));
            if (resolved == null) {
                throw new UnsatisfiedResolutionException("Cannot resolve parameter " + p.getName() + " of type "
                        + p.getParameterizedType().getTypeName() + " of " + phase
                        + ": it matches neither the triggering event, a result of an earlier phase, "
                        + "the LargeLanguageModel nor a CDI bean");
            }
            return resolved;
        });
        return beanManager.getReference(bean, beanType(parameter), context);
    }

    private Annotation[] qualifiers(Parameter parameter) {
        List<Annotation> qualifiers = new ArrayList<>();
        for (Annotation annotation : parameter.getAnnotations()) {
            if (beanManager.isQualifier(annotation.annotationType())) {
                qualifiers.add(annotation);
            }
        }
        return qualifiers.toArray(new Annotation[0]);
    }

    private static Type beanType(Parameter parameter) {
        Type type = parameter.getParameterizedType();
        if (type instanceof Class<?> c && c.isPrimitive()) {
            return box(c);
        }
        if (type instanceof ParameterizedType || type instanceof Class<?>) {
            return type;
        }
        return parameter.getType();
    }

    static Class<?> box(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        if (type == boolean.class) return Boolean.class;
        if (type == int.class) return Integer.class;
        if (type == long.class) return Long.class;
        if (type == double.class) return Double.class;
        if (type == float.class) return Float.class;
        if (type == short.class) return Short.class;
        if (type == byte.class) return Byte.class;
        if (type == char.class) return Character.class;
        return Void.class;
    }
}
