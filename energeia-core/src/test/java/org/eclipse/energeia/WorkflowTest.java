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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.ai.agent.Action;
import jakarta.ai.agent.Agent;
import jakarta.ai.agent.Decision;
import jakarta.ai.agent.LargeLanguageModel;
import jakarta.ai.agent.HandleException;
import jakarta.ai.agent.Outcome;
import jakarta.ai.agent.Result;
import jakarta.ai.agent.Trigger;
import jakarta.ai.agent.WorkflowScoped;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObserverException;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InterceptorBinding;
import jakarta.interceptor.InvocationContext;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.jboss.weld.environment.se.Weld;
import org.jboss.weld.environment.se.WeldContainer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs agents in Weld SE with Energeia's extension and the TCK model.
 */
class WorkflowTest {

    private static WeldContainer container;

    @BeforeAll
    static void start() {
        System.setProperty("energeia.llm.provider", "tck");
        container = new Weld("workflow-test")
                .disableDiscovery()
                .addExtension(new org.eclipse.energeia.cdi.EnergeiaExtension())
                .addBeanClasses(
                        Recorder.class,
                        Service.class,
                        PipelineAgent.class,
                        StoppingAgent.class,
                        DeclarationOrderAgent.class,
                        PriorityAgent.class,
                        RecoveringAgent.class,
                        FailingAgent.class,
                        ScopedAgent.class,
                        ConcurrentAgent.class,
                        Barrier.class,
                        InterceptedAgent.class,
                        Traced.class,
                        TracingInterceptor.class,
                        InheritingAgent.class,
                        ImplicitAgent.class)
                .addInterceptor(TracingInterceptor.class)
                .initialize();
    }

    @AfterAll
    static void stop() {
        container.close();
        System.clearProperty("energeia.llm.provider");
    }

    private Recorder recorder;

    @BeforeEach
    void reset() {
        recorder = container.select(Recorder.class).get();
        recorder.reset();
    }

    private static <T> void fire(Class<T> type, T event) {
        container.getBeanManager().getEvent().select(type).fire(event);
    }

    @ApplicationScoped
    public static class Recorder {
        private final List<String> entries = Collections.synchronizedList(new ArrayList<>());
        private final Map<String, Object> values = new ConcurrentHashMap<>();

        public void add(String entry) {
            entries.add(entry);
        }

        public void put(String key, Object value) {
            values.put(key, value);
        }

        public List<String> entries() {
            return List.copyOf(entries);
        }

        public Object value(String key) {
            return values.get(key);
        }

        public void reset() {
            entries.clear();
            values.clear();
        }
    }

    @ApplicationScoped
    public static class Service {
        public String name() {
            return "service";
        }
    }

    public record Order(String id) {}

    public record Plan(String text) {}

    public record Shipment(String carrier) {}

    @Agent
    @ApplicationScoped
    public static class PipelineAgent {
        @Inject
        Recorder recorder;

        @Inject
        LargeLanguageModel llm;

        @Trigger
        public Plan onOrder(@Observes Order order, LargeLanguageModel model) {
            recorder.add("trigger " + order.id());
            return new Plan(model.query("plan for {}", order.id()));
        }

        @Decision(order = 1)
        public Result approve(Order order, Plan plan) {
            recorder.add("decision " + plan.text());
            return new Result(true, new Shipment("post"));
        }

        @Action(order = 2)
        public Shipment ship(Shipment shipment, Service service) {
            recorder.add("action " + shipment.carrier() + " " + service.name());
            return new Shipment("express");
        }

        @Outcome
        public void done(Order order, Plan plan, Shipment shipment) {
            recorder.add("outcome " + shipment.carrier());
            recorder.put("history", llm.query("[tck:history]"));
        }
    }

    @Test
    void runsPhasesInOrderAndPassesResultsForward() {
        fire(Order.class, new Order("42"));
        assertEquals(
                List.of("trigger 42", "decision plan for 42", "action post service", "outcome express"),
                recorder.entries());
        assertEquals("plan for 42", recorder.value("history"));
    }

    public record StopEvent(String mode) {}

    @Agent
    @ApplicationScoped
    public static class StoppingAgent {
        @Inject
        Recorder recorder;

        @Trigger
        public void onEvent(StopEvent event) {
            recorder.add("trigger");
        }

        @Decision(order = 1)
        public Object decide(StopEvent event) {
            recorder.add("decision");
            return switch (event.mode()) {
                case "false" -> Boolean.FALSE;
                case "result" -> new Result(false, "no");
                case "null" -> null;
                default -> Boolean.TRUE;
            };
        }

        @Action(order = 2)
        public void act() {
            recorder.add("action");
        }

        @Outcome
        public void done() {
            recorder.add("outcome");
        }
    }

    @Test
    void negativeDecisionsStopTheWorkflow() {
        for (String mode : List.of("false", "result", "null")) {
            recorder.reset();
            fire(StopEvent.class, new StopEvent(mode));
            assertEquals(List.of("trigger", "decision"), recorder.entries(), mode);
        }
        recorder.reset();
        fire(StopEvent.class, new StopEvent("true"));
        assertEquals(List.of("trigger", "decision", "action", "outcome"), recorder.entries());
    }

    public record DeclarationEvent() {}

    /** No explicit order: source declaration order applies, whatever reflection returns. */
    @Agent
    @ApplicationScoped
    public static class DeclarationOrderAgent {
        @Inject
        Recorder recorder;

        @Trigger
        public void onEvent(DeclarationEvent event) {}

        @Action
        public void zulu() {
            recorder.add("zulu");
        }

        @Decision
        public boolean alpha() {
            recorder.add("alpha");
            return true;
        }

        @Action
        public void mike() {
            recorder.add("mike");
        }

        @Action
        public void bravo() {
            recorder.add("bravo");
        }
    }

    @Test
    void unorderedStepsRunInDeclarationOrder() {
        fire(DeclarationEvent.class, new DeclarationEvent());
        assertEquals(List.of("zulu", "alpha", "mike", "bravo"), recorder.entries());
    }

    public record PriorityEvent() {}

    /** {@code order = 0} written explicitly counts as ordered, so this agent is consistent. */
    @Agent
    @ApplicationScoped
    public static class PriorityAgent {
        @Inject
        Recorder recorder;

        @Trigger
        public void onEvent(PriorityEvent event) {}

        @Action(order = 5)
        @Priority(1)
        public void second() {
            recorder.add("second");
        }

        @Action(order = 0)
        public void first() {
            recorder.add("first");
        }

        @Decision(order = 3)
        public boolean third() {
            recorder.add("third");
            return true;
        }
    }

    @Test
    void priorityWinsOverOrderAndExplicitZeroCounts() {
        fire(PriorityEvent.class, new PriorityEvent());
        assertEquals(List.of("first", "second", "third"), recorder.entries());
    }

    public static class DomainException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public DomainException(String message) {
            super(message);
        }
    }

    public static class SpecificException extends DomainException {
        private static final long serialVersionUID = 1L;

        public SpecificException(String message) {
            super(message);
        }
    }

    public record RecoverEvent(String failIn) {}

    @Agent
    @ApplicationScoped
    public static class RecoveringAgent {
        @Inject
        Recorder recorder;

        @Trigger
        public void onEvent(RecoverEvent event) {
            recorder.add("trigger");
            fail("trigger", event);
        }

        @Decision(order = 1)
        public boolean decide(RecoverEvent event) {
            recorder.add("decision");
            fail("decision", event);
            return true;
        }

        @Action(order = 2)
        public void act(RecoverEvent event) {
            recorder.add("action");
            fail("action", event);
        }

        @Outcome
        public void done(RecoverEvent event) {
            recorder.add("outcome");
            fail("outcome", event);
        }

        @HandleException
        public void onSpecific(SpecificException e, RecoverEvent event) {
            recorder.add("specific " + e.getMessage());
        }

        @HandleException
        public void onAny(Exception e) {
            recorder.add("any " + e.getMessage());
        }

        private static void fail(String phase, RecoverEvent event) {
            if (event.failIn().equals(phase)) {
                throw new SpecificException(phase);
            }
        }
    }

    @Test
    void mostSpecificHandlerRecovers() {
        // After the handler recovers, the workflow continues with the next step.
        Map<String, List<String>> expected = Map.of(
                "trigger", List.of("trigger", "specific trigger", "decision", "action", "outcome"),
                "decision", List.of("trigger", "decision", "specific decision", "action", "outcome"),
                "action", List.of("trigger", "decision", "action", "specific action", "outcome"),
                "outcome", List.of("trigger", "decision", "action", "outcome", "specific outcome"));
        expected.forEach((phase, entries) -> {
            recorder.reset();
            fire(RecoverEvent.class, new RecoverEvent(phase));
            assertEquals(entries, recorder.entries(), phase);
        });
    }

    public record FailEvent() {}

    @Agent
    @ApplicationScoped
    public static class FailingAgent {
        @Inject
        Recorder recorder;

        static volatile DomainException thrown;

        @Trigger
        public void onEvent(FailEvent event) {}

        @Action
        public void act() {
            thrown = new DomainException("action");
            throw thrown;
        }

        @HandleException
        public void onError(DomainException e) {
            recorder.add("handler");
            throw e;
        }

        @Outcome
        public void done() {
            recorder.add("outcome");
        }
    }

    @Test
    void rethrownExceptionReachesTheCallerAndSkipsTheOutcome() {
        ObserverException e = assertThrows(ObserverException.class, () -> fire(FailEvent.class, new FailEvent()));
        assertSame(FailingAgent.thrown, e.getCause());
        assertEquals(List.of("handler"), recorder.entries());
    }

    public record ScopedEvent(String id) {}

    @Agent
    public static class ScopedAgent {
        private static final AtomicInteger INSTANCES = new AtomicInteger();

        @Inject
        Recorder recorder;

        private int instance;

        @PostConstruct
        void init() {
            instance = INSTANCES.incrementAndGet();
            recorder.add("construct " + instance);
        }

        @PreDestroy
        void destroy() {
            recorder.add("destroy " + instance);
        }

        @Trigger
        public void onEvent(ScopedEvent event) {
            recorder.add("trigger " + instance);
        }

        @Action
        public void act() {
            recorder.add("action " + instance);
        }
    }

    @Test
    void workflowScopedAgentLivesForOneWorkflow() {
        fire(ScopedEvent.class, new ScopedEvent("a"));
        fire(ScopedEvent.class, new ScopedEvent("b"));
        List<String> entries = recorder.entries();
        assertEquals(8, entries.size(), entries.toString());
        String first = entries.get(0).substring("construct ".length());
        String second = entries.get(4).substring("construct ".length());
        assertNotEquals(first, second);
        assertEquals(
                List.of("construct " + first, "trigger " + first, "action " + first, "destroy " + first),
                entries.subList(0, 4));
        assertEquals(
                List.of("construct " + second, "trigger " + second, "action " + second, "destroy " + second),
                entries.subList(4, 8));
        assertEquals(WorkflowScoped.class, container.getBeanManager()
                .getBeans(ScopedAgent.class).iterator().next().getScope());
    }

    @ApplicationScoped
    public static class Barrier {
        volatile CyclicBarrier barrier;

        public void arm(int parties) {
            barrier = new CyclicBarrier(parties);
        }

        public void await() throws Exception {
            barrier.await(30, TimeUnit.SECONDS);
        }
    }

    public record ConcurrentEvent(String marker) {}

    @Agent
    public static class ConcurrentAgent {
        @Inject
        LargeLanguageModel llm;

        @Inject
        Barrier barrier;

        @Inject
        Recorder recorder;

        private String marker;

        @Trigger
        public void onEvent(ConcurrentEvent event) throws Exception {
            marker = event.marker();
            barrier.await();
            llm.query("turn {}", marker);
        }

        @Outcome
        public void done(ConcurrentEvent event) {
            recorder.put(event.marker(), marker + "|" + llm.query("[tck:history]"));
        }
    }

    @Test
    void concurrentWorkflowsKeepTheirOwnStateAndConversation() throws Exception {
        int workflows = 6;
        container.select(Barrier.class).get().arm(workflows);
        ExecutorService pool = Executors.newFixedThreadPool(workflows);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < workflows; i++) {
                String marker = "wf" + i;
                futures.add(pool.submit(() -> fire(ConcurrentEvent.class, new ConcurrentEvent(marker))));
            }
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        for (int i = 0; i < workflows; i++) {
            assertEquals("wf" + i + "|turn wf" + i, recorder.value("wf" + i));
        }
    }

    @InterceptorBinding
    @Target({ElementType.TYPE, ElementType.METHOD})
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Traced {}

    @Traced
    @Interceptor
    public static class TracingInterceptor {
        @Inject
        Recorder recorder;

        @AroundInvoke
        public Object trace(InvocationContext context) throws Exception {
            recorder.add("before " + context.getMethod().getName());
            return context.proceed();
        }
    }

    public record InterceptedEvent() {}

    @Agent
    @ApplicationScoped
    public static class InterceptedAgent {
        @Inject
        Recorder recorder;

        @Trigger
        @Traced
        public void onEvent(InterceptedEvent event) {
            recorder.add("trigger");
        }

        @Outcome
        @Traced
        public void done() {
            recorder.add("outcome");
        }
    }

    @Test
    void phasesAreInvokedThroughTheContextualReference() {
        fire(InterceptedEvent.class, new InterceptedEvent());
        assertEquals(List.of("before onEvent", "trigger", "before done", "outcome"), recorder.entries());
    }

    public static class BaseAgent {
        @Inject
        Recorder recorder;

        @Action
        public void inherited() {
            recorder.add("inherited");
        }

        @Action
        public void overridden() {
            recorder.add("base overridden");
        }
    }

    public record InheritEvent() {}

    @Agent
    @ApplicationScoped
    public static class InheritingAgent extends BaseAgent {
        @Trigger
        public void onEvent(InheritEvent event) {}

        @Override
        public void overridden() {
            recorder.add("unannotated override");
        }
    }

    @Test
    void inheritedPhasesRunAndUnannotatedOverridesDoNot() {
        fire(InheritEvent.class, new InheritEvent());
        assertEquals(List.of("inherited"), recorder.entries());
    }

    public record ImplicitEvent(String text) {}

    /** No {@code @Observes}: the event is the parameter CDI cannot inject. */
    @Agent
    @ApplicationScoped
    public static class ImplicitAgent {
        @Inject
        Recorder recorder;

        @Trigger
        public void onEvent(Service service, ImplicitEvent event, LargeLanguageModel llm) {
            recorder.add(service.name() + " " + llm.query(event.text()));
        }
    }

    @Test
    void triggerWithoutObservesFindsTheEventParameter() {
        fire(ImplicitEvent.class, new ImplicitEvent("echo"));
        assertEquals(List.of("service echo"), recorder.entries());
    }

    @Test
    void facadeWorksOutsideAWorkflow() {
        LargeLanguageModel llm = container.select(LargeLanguageModel.class).get();
        assertEquals("hello world", llm.query("hello {}", "world"));
        assertEquals("count 3, done true", llm.query("count {}, done {}", 3, true));
        assertEquals("[\"a\",\"b\"]", llm.query("{}", List.of("a", "b")));
        assertEquals("Summarize\nSome text", llm.query("Summarize", "Some text"));
        assertEquals(new Order("7"), llm.query("{\"id\":\"{}\"}", Order.class, "7"));
        assertInstanceOf(LargeLanguageModel.class, llm.unwrap(Object.class));
        assertThrows(IllegalArgumentException.class, () -> llm.unwrap(String.class));
    }
}
