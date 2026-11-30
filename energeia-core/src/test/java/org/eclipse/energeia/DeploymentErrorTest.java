/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.ai.agent.Action;
import jakarta.ai.agent.Agent;
import jakarta.ai.agent.Decision;
import jakarta.ai.agent.Outcome;
import jakarta.ai.agent.Trigger;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;

import org.jboss.weld.environment.se.Weld;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Each agent breaks one rule the specification makes a deployment error.
 */
class DeploymentErrorTest {

    public record Ping() {}

    public record Pong() {}

    @Agent
    @ApplicationScoped
    public static class NoTrigger {
        @Action
        public void act() {}
    }

    @Agent
    @ApplicationScoped
    public static class TwoTriggers {
        @Trigger
        public void a(@Observes Ping ping) {}

        @Trigger
        public void b(@Observes Pong pong) {}
    }

    @Agent
    @ApplicationScoped
    public static class TwoOutcomes {
        @Trigger
        public void on(Ping ping) {}

        @Outcome
        public void a() {}

        @Outcome
        public void b() {}
    }

    @Agent
    @ApplicationScoped
    public static class TwoPhases {
        @Trigger
        public void on(Ping ping) {}

        @Action
        @Decision
        public boolean both() {
            return true;
        }
    }

    @Agent
    @ApplicationScoped
    public static class MixedOrder {
        @Trigger
        public void on(Ping ping) {}

        @Action(order = 0)
        public void ordered() {}

        @Action
        public void unordered() {}
    }

    @Agent
    @ApplicationScoped
    public static class MixedPriority {
        @Trigger
        public void on(Ping ping) {}

        @Action
        @Priority(1)
        public void prioritized() {}

        @Decision
        public boolean unordered() {
            return true;
        }
    }

    @Agent
    @ApplicationScoped
    public static class TwoEvents {
        @Trigger
        public void on(Ping ping, Pong pong) {}
    }

    @Agent
    @Dependent
    public static class DependentAgent {
        @Trigger
        public void on(Ping ping) {}
    }

    @Agent
    public static class WorkflowScopedObserver {
        @Trigger
        public void on(Ping ping) {}

        public void observe(@Observes Pong pong) {}
    }

    @Agent
    @ApplicationScoped
    public static class OutcomeWithResult {
        @Trigger
        public void on(Ping ping) {}

        @Outcome
        public String done() {
            return "";
        }
    }

    @Agent
    @ApplicationScoped
    public static class HandlerWithoutException {
        @Trigger
        public void on(Ping ping) {}

        @jakarta.ai.agent.HandleException
        public void handle(String notAnException) {}
    }

    @ParameterizedTest
    @ValueSource(classes = {
        NoTrigger.class,
        TwoTriggers.class,
        TwoOutcomes.class,
        TwoPhases.class,
        MixedOrder.class,
        MixedPriority.class,
        TwoEvents.class,
        DependentAgent.class,
        WorkflowScopedObserver.class,
        OutcomeWithResult.class,
        HandlerWithoutException.class
    })
    void invalidAgentFailsDeployment(Class<?> agent) {
        System.setProperty("energeia.llm.provider", "tck");
        try {
            RuntimeException e = assertThrows(RuntimeException.class, () -> new Weld("error-" + agent.getSimpleName())
                    .disableDiscovery()
                    .addExtension(new org.eclipse.energeia.cdi.EnergeiaExtension())
                    .addBeanClasses(agent, Ping.class, Pong.class)
                    .initialize()
                    .close());
            assertTrue(e.getClass().getName().contains("Definition") || e.getClass().getName().contains("Deployment"),
                    e.toString());
        } finally {
            System.clearProperty("energeia.llm.provider");
        }
    }
}
