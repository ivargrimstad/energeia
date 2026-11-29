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

import jakarta.enterprise.context.spi.Contextual;
import jakarta.enterprise.context.spi.CreationalContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * One execution of an agent's workflow: the workflow context the specification defines. It holds
 * the workflow state (the triggering event and every value returned by a phase), the instances of
 * {@code @WorkflowScoped} beans, and per-workflow attributes such as the LLM conversation.
 * <p>
 * A workflow is bound to the thread that runs it. Workflows nest: an event fired from a phase may
 * trigger another agent, whose workflow is active until it ends and the outer one is restored.
 */
public final class Workflow {

    private static final Logger LOG = Logger.getLogger(Workflow.class.getName());
    private static final ThreadLocal<Workflow> CURRENT = new ThreadLocal<>();

    private final String id = UUID.randomUUID().toString();
    private final AgentModel agent;
    private final Object event;
    private final List<Object> results = new ArrayList<>();
    private final Map<Contextual<?>, Instance<?>> beans = new LinkedHashMap<>();
    private final Map<Class<?>, Object> attributes = new HashMap<>();
    private boolean destroyed;

    Workflow(AgentModel agent, Object event) {
        this.agent = agent;
        this.event = event;
    }

    /**
     * @return the workflow active on the current thread, or {@code null}
     */
    public static Workflow current() {
        return CURRENT.get();
    }

    static Workflow activate(Workflow workflow) {
        Workflow previous = CURRENT.get();
        CURRENT.set(workflow);
        return previous;
    }

    static void restore(Workflow previous) {
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }

    public String id() {
        return id;
    }

    public AgentModel agent() {
        return agent;
    }

    public Object event() {
        return event;
    }

    synchronized void addResult(Object value) {
        if (value != null) {
            results.add(value);
        }
    }

    /**
     * @return the most recently produced value assignable to the type, or {@code null}
     */
    synchronized Object latestResult(Class<?> type) {
        for (int i = results.size() - 1; i >= 0; i--) {
            if (type.isInstance(results.get(i))) {
                return results.get(i);
            }
        }
        return null;
    }

    /**
     * Returns a per-workflow attribute, creating it on first use. The attribute lives as long as the
     * workflow.
     */
    public synchronized <T> T attribute(Class<T> key, Supplier<T> factory) {
        return key.cast(attributes.computeIfAbsent(key, k -> factory.get()));
    }

    synchronized <T> T get(Contextual<T> contextual) {
        @SuppressWarnings("unchecked")
        Instance<T> instance = (Instance<T>) beans.get(contextual);
        return instance == null ? null : instance.value();
    }

    <T> T get(Contextual<T> contextual, CreationalContext<T> creationalContext) {
        synchronized (this) {
            T existing = get(contextual);
            if (existing != null || creationalContext == null) {
                return existing;
            }
            if (destroyed) {
                throw new IllegalStateException("Workflow " + id + " has ended");
            }
        }
        // Create outside the lock: creation may itself look up other workflow-scoped beans.
        T created = contextual.create(creationalContext);
        synchronized (this) {
            T existing = get(contextual);
            if (existing != null) {
                contextual.destroy(created, creationalContext);
                return existing;
            }
            beans.put(contextual, new Instance<>(contextual, created, creationalContext));
            return created;
        }
    }

    void destroy(Contextual<?> contextual) {
        Instance<?> instance;
        synchronized (this) {
            instance = beans.remove(contextual);
        }
        if (instance != null) {
            instance.destroy();
        }
    }

    /**
     * Ends the workflow: destroys its {@code @WorkflowScoped} instances, most recently created first,
     * and discards its state.
     */
    void end() {
        List<Instance<?>> instances;
        synchronized (this) {
            destroyed = true;
            instances = new ArrayList<>(beans.values());
            beans.clear();
            results.clear();
            attributes.clear();
        }
        for (int i = instances.size() - 1; i >= 0; i--) {
            try {
                instances.get(i).destroy();
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Failed to destroy a @WorkflowScoped instance of workflow " + id, e);
            }
        }
    }

    private record Instance<T>(Contextual<T> contextual, T value, CreationalContext<T> creationalContext) {
        void destroy() {
            contextual.destroy(value, creationalContext);
        }
    }
}
