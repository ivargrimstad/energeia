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

import jakarta.ai.agent.Result;
import jakarta.enterprise.context.spi.Context;
import jakarta.enterprise.context.spi.CreationalContext;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;

import java.util.logging.Level;
import java.util.logging.Logger;

import org.eclipse.energeia.workflow.PhaseMethod.Phase;

/**
 * Runs agent workflows: trigger, then decisions and actions in order, then the outcome, with
 * {@code @OnException} handling around every phase.
 * <p>
 * Each workflow gets its own workflow context, active on the running thread for the whole run, and
 * phases are invoked on the agent's contextual reference so interceptors apply.
 */
public final class WorkflowEngine {

    private static final Logger LOG = Logger.getLogger(WorkflowEngine.class.getName());

    /** Returned by {@link #invoke} when the phase itself failed and a handler recovered. */
    private static final Object HANDLED = new Object();

    /**
     * Returned by {@link #invoke} when the phase never ran, because its parameters could not be
     * resolved or failed validation, and a handler recovered.
     */
    private static final Object REJECTED = new Object();

    private final BeanManager beanManager;
    private final ParameterResolver resolver;
    private final ParameterValidator validator;

    public WorkflowEngine(BeanManager beanManager) {
        this.beanManager = beanManager;
        this.resolver = new ParameterResolver(beanManager);
        this.validator = new ParameterValidator(beanManager);
    }

    /**
     * Runs one workflow of the agent, triggered by the event.
     *
     * @throws Exception the exception of a failed phase when no handler matched, or the exception a
     *         handler threw. It propagates to whoever fired the event.
     */
    public void run(AgentModel agent, Object event) throws Exception {
        Bean<?> bean = agent.bean();
        if (bean == null) {
            throw new IllegalStateException(agent + " is not a CDI bean");
        }
        Workflow workflow = new Workflow(agent, event);
        Workflow previous = Workflow.activate(workflow);
        CreationalContext<?> context = beanManager.createCreationalContext(null);
        if (LOG.isLoggable(Level.FINE)) {
            LOG.fine("Starting workflow " + workflow.id() + " of " + agent + " for " + event);
        }
        try {
            Object reference = beanManager.getReference(bean, agent.agentClass(), context);
            execute(workflow, reference, context);
        } finally {
            try {
                workflow.end();
            } finally {
                context.release();
                Workflow.restore(previous);
                if (LOG.isLoggable(Level.FINE)) {
                    LOG.fine("Ended workflow " + workflow.id() + " of " + agent);
                }
            }
        }
    }

    private void execute(Workflow workflow, Object agent, CreationalContext<?> context) throws Exception {
        AgentModel model = workflow.agent();

        // After a handler recovers from a failed phase, the workflow continues with the next step.
        // A trigger or decision whose input was rejected never ran, so the workflow ends there:
        // nothing triggered it, and nothing decided to proceed.
        Object triggered = invoke(workflow, agent, model.trigger(), context);
        if (triggered == REJECTED) {
            return;
        }
        if (triggered != HANDLED) {
            workflow.addResult(triggered);
        }

        for (PhaseMethod step : model.steps()) {
            Object value = invoke(workflow, agent, step, context);
            if (value == REJECTED && step.phase() == Phase.DECISION) {
                return;
            }
            if (value == HANDLED || value == REJECTED) {
                continue;
            }
            if (step.phase() == Phase.DECISION) {
                if (!proceed(workflow, step, value)) {
                    if (LOG.isLoggable(Level.FINE)) {
                        LOG.fine(step + " stopped workflow " + workflow.id());
                    }
                    return;
                }
            } else {
                workflow.addResult(value);
            }
        }

        if (model.outcome() != null) {
            invoke(workflow, agent, model.outcome(), context);
        }
    }

    /**
     * The agent's contextual instance rather than its client proxy, which Jakarta Validation needs to
     * find the constraints declared on the agent class. Created if the workflow has not used it yet.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object instance(Workflow workflow) {
        Bean bean = workflow.agent().bean();
        Context scope = beanManager.getContext(bean.getScope());
        Object instance = scope.get(bean);
        return instance != null ? instance : scope.get(bean, beanManager.createCreationalContext(bean));
    }

    /**
     * Interprets a decision's return value: {@code boolean}, {@link Result} or a domain object, which
     * proceeds when non-{@code null}. Data the decision passes on becomes workflow state.
     */
    private static boolean proceed(Workflow workflow, PhaseMethod decision, Object value) {
        if (!decision.returnsValue()) {
            return true;
        }
        if (value instanceof Boolean proceed) {
            return proceed;
        }
        if (value instanceof Result result) {
            workflow.addResult(result.details());
            return result.success();
        }
        if (value == null) {
            return false;
        }
        workflow.addResult(value);
        return true;
    }

    /**
     * Resolves, validates and invokes a phase. If it fails, the most specific {@code @OnException}
     * method handles the exception; if none matches, the exception propagates. A handler's own
     * exceptions, including failed validation of its parameters, are not handled again.
     *
     * @return the phase's return value; {@link #REJECTED} if its parameters could not be resolved or
     *         failed validation and a handler recovered; {@link #HANDLED} if the phase itself failed
     *         and a handler recovered
     */
    private Object invoke(Workflow workflow, Object agent, PhaseMethod phase, CreationalContext<?> context)
            throws Exception {
        Object[] arguments;
        try {
            arguments = resolver.resolve(workflow, phase, null, context);
            if (phase.validated()) {
                validator.validate(instance(workflow), phase, arguments);
            }
        } catch (Exception rejection) {
            handle(workflow, agent, phase, rejection, context);
            return REJECTED;
        }
        try {
            return phase.invoke(agent, arguments);
        } catch (Exception failure) {
            handle(workflow, agent, phase, failure, context);
            return HANDLED;
        }
    }

    private void handle(
            Workflow workflow, Object agent, PhaseMethod phase, Exception failure, CreationalContext<?> context)
            throws Exception {
        PhaseMethod handler = workflow.agent().exceptionHandlerFor(failure);
        if (handler == null) {
            throw failure;
        }
        if (LOG.isLoggable(Level.FINE)) {
            LOG.log(Level.FINE, phase + " failed; handling with " + handler, failure);
        }
        Object[] arguments = resolver.resolve(workflow, handler, failure, context);
        if (handler.validated()) {
            validator.validate(instance(workflow), handler, arguments);
        }
        handler.invoke(agent, arguments);
    }
}
