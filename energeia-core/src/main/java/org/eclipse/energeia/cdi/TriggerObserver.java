/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia.cdi;

import jakarta.enterprise.event.ObserverException;
import jakarta.enterprise.event.Reception;
import jakarta.enterprise.event.TransactionPhase;
import jakarta.enterprise.inject.spi.EventContext;
import jakarta.enterprise.inject.spi.ObserverMethod;

import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import java.util.Set;

import org.eclipse.energeia.workflow.AgentModel;
import org.eclipse.energeia.workflow.WorkflowEngine;

/**
 * Observes an agent's triggering event and runs a workflow for each occurrence.
 * <p>
 * Implemented as an {@link ObserverMethod} rather than with the observer configurator so that an
 * unchecked exception from the workflow reaches whoever fired the event unchanged, exactly as it
 * would from an ordinary observer method.
 */
final class TriggerObserver implements ObserverMethod<Object> {

    private final AgentModel agent;
    private final WorkflowEngine engine;
    private final Type observedType;
    private final Set<Annotation> qualifiers;
    private final TransactionPhase transactionPhase;
    private final int priority;
    private final boolean async;

    TriggerObserver(
            AgentModel agent,
            WorkflowEngine engine,
            Type observedType,
            Set<Annotation> qualifiers,
            TransactionPhase transactionPhase,
            int priority,
            boolean async) {
        this.agent = agent;
        this.engine = engine;
        this.observedType = observedType;
        this.qualifiers = Set.copyOf(qualifiers);
        this.transactionPhase = transactionPhase;
        this.priority = priority;
        this.async = async;
    }

    @Override
    public Class<?> getBeanClass() {
        return agent.agentClass();
    }

    @Override
    public Type getObservedType() {
        return observedType;
    }

    @Override
    public Set<Annotation> getObservedQualifiers() {
        return qualifiers;
    }

    @Override
    public Reception getReception() {
        return Reception.ALWAYS;
    }

    @Override
    public TransactionPhase getTransactionPhase() {
        return transactionPhase;
    }

    @Override
    public int getPriority() {
        return priority;
    }

    @Override
    public boolean isAsync() {
        return async;
    }

    @Override
    public void notify(EventContext<Object> context) {
        notify(context.getEvent());
    }

    @Override
    public void notify(Object event) {
        try {
            engine.run(agent, event);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ObserverException(e);
        }
    }

    @Override
    public String toString() {
        return "Trigger observer of " + agent + " for " + observedType.getTypeName();
    }
}
