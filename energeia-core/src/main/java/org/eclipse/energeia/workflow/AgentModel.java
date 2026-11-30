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

import jakarta.enterprise.inject.spi.Bean;

import java.lang.reflect.Method;
import java.util.List;

/**
 * Everything Energeia knows about one {@code @Agent} class: its phase methods in execution order
 * and, once CDI has created it, its bean.
 */
public final class AgentModel {

    private final Class<?> agentClass;
    private final String name;
    private final String description;
    private final PhaseMethod trigger;
    private final List<PhaseMethod> steps;
    private final PhaseMethod outcome;
    private final List<PhaseMethod> exceptionHandlers;
    private final List<Method> generalObservers;
    private final List<Integer> eventCandidates;
    private volatile Bean<?> bean;

    AgentModel(
            Class<?> agentClass,
            String name,
            String description,
            PhaseMethod trigger,
            List<PhaseMethod> steps,
            PhaseMethod outcome,
            List<PhaseMethod> exceptionHandlers,
            List<Method> generalObservers,
            List<Integer> eventCandidates) {
        this.agentClass = agentClass;
        this.name = name;
        this.description = description;
        this.trigger = trigger;
        this.steps = List.copyOf(steps);
        this.outcome = outcome;
        this.exceptionHandlers = List.copyOf(exceptionHandlers);
        this.generalObservers = List.copyOf(generalObservers);
        this.eventCandidates = List.copyOf(eventCandidates);
    }

    public Class<?> agentClass() {
        return agentClass;
    }

    /** The agent's name: {@code @Agent(name)} or the decapitalized simple class name. */
    public String name() {
        return name;
    }

    public String description() {
        return description;
    }

    public PhaseMethod trigger() {
        return trigger;
    }

    /** Decisions and actions, in execution order. */
    public List<PhaseMethod> steps() {
        return steps;
    }

    /** The outcome method, or {@code null}. */
    public PhaseMethod outcome() {
        return outcome;
    }

    public List<PhaseMethod> exceptionHandlers() {
        return exceptionHandlers;
    }

    /** Observer methods that are not the trigger; allowed only on {@code @ApplicationScoped} agents. */
    public List<Method> generalObservers() {
        return generalObservers;
    }

    /**
     * When the trigger has no {@code @Observes} parameter and several parameters other than the
     * {@code LargeLanguageModel}, the indexes the event parameter must be chosen from once CDI can
     * tell which of them are beans. Empty when the event parameter is already known.
     */
    public List<Integer> eventCandidates() {
        return eventCandidates;
    }

    public Bean<?> bean() {
        return bean;
    }

    public void bean(Bean<?> bean) {
        this.bean = bean;
    }

    /**
     * Selects the {@code @HandleException} method for an exception: the one whose exception parameter
     * is the closest supertype of the exception's class.
     *
     * @return the handler, or {@code null} if none matches
     */
    PhaseMethod exceptionHandlerFor(Throwable exception) {
        PhaseMethod best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (PhaseMethod handler : exceptionHandlers) {
            Class<?> handled = handler.method().getParameterTypes()[0];
            int distance = distance(exception.getClass(), handled);
            if (distance < bestDistance) {
                best = handler;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static int distance(Class<?> thrown, Class<?> handled) {
        if (!handled.isAssignableFrom(thrown)) {
            return Integer.MAX_VALUE;
        }
        if (handled.isInterface()) {
            return Integer.MAX_VALUE - 1; // matches, but less specific than any class in the hierarchy
        }
        int distance = 0;
        for (Class<?> c = thrown; c != null && c != handled; c = c.getSuperclass()) {
            distance++;
        }
        return distance;
    }

    @Override
    public String toString() {
        return "Agent " + name + " (" + agentClass.getName() + ")";
    }
}
