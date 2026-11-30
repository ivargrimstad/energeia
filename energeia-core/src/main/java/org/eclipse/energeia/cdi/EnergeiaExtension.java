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

import jakarta.ai.agent.Agent;
import jakarta.ai.agent.LargeLanguageModel;
import jakarta.ai.agent.Trigger;
import jakarta.ai.agent.WorkflowScoped;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Dependent;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.enterprise.event.TransactionPhase;
import jakarta.enterprise.inject.spi.AfterBeanDiscovery;
import jakarta.enterprise.inject.spi.AfterDeploymentValidation;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.enterprise.inject.spi.BeforeShutdown;
import jakarta.enterprise.inject.spi.DefinitionException;
import jakarta.enterprise.inject.spi.DeploymentException;
import jakarta.enterprise.inject.spi.ObserverMethod;
import jakarta.enterprise.inject.spi.Extension;
import jakarta.enterprise.inject.spi.ProcessAnnotatedType;
import jakarta.enterprise.inject.spi.ProcessBean;
import jakarta.enterprise.inject.spi.ProcessManagedBean;
import jakarta.enterprise.inject.spi.WithAnnotations;
import jakarta.enterprise.util.AnnotationLiteral;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.eclipse.energeia.llm.ChatModels;
import org.eclipse.energeia.llm.LargeLanguageModelFacade;
import org.eclipse.energeia.workflow.AgentIntrospector;
import org.eclipse.energeia.workflow.AgentModel;
import org.eclipse.energeia.workflow.WorkflowContext;
import org.eclipse.energeia.workflow.WorkflowEngine;

/**
 * The CDI portable extension that implements Jakarta Agentic AI.
 * <ul>
 *   <li>Discovers {@code @Agent} classes and checks the rules the specification makes deployment
 *       errors.</li>
 *   <li>Takes the trigger away from CDI's own event delivery and registers an observer that starts
 *       a workflow for each matching event instead, so a {@code @WorkflowScoped} agent is created
 *       inside its workflow context.</li>
 *   <li>Registers the {@code @WorkflowScoped} context and the {@link LargeLanguageModel} bean.</li>
 * </ul>
 */
public class EnergeiaExtension implements Extension {

    private static final Logger LOG = Logger.getLogger(EnergeiaExtension.class.getName());

    private final Map<Class<?>, AgentModel> agents = new LinkedHashMap<>();
    private final List<String> problems = new ArrayList<>();
    private ChatModels chatModels;
    private boolean applicationModel;

    /** The {@code @WorkflowScoped} default an agent gets when it declares no scope of its own. */
    @SuppressWarnings("all")
    private static final class WorkflowScopedLiteral extends AnnotationLiteral<WorkflowScoped> implements WorkflowScoped {
        private static final long serialVersionUID = 1L;
        static final WorkflowScopedLiteral INSTANCE = new WorkflowScopedLiteral();
    }

    <T> void discoverAgent(
            @Observes @WithAnnotations(Agent.class) ProcessAnnotatedType<T> event, BeanManager beanManager) {
        if (!event.getAnnotatedType().isAnnotationPresent(Agent.class)) {
            return;
        }
        Class<T> agentClass = event.getAnnotatedType().getJavaClass();
        AgentIntrospector.Result result = AgentIntrospector.introspect(agentClass);
        if (!result.errors().isEmpty()) {
            problems.addAll(result.errors());
            return;
        }
        agents.put(agentClass, result.model());

        // An agent that declares no scope is @WorkflowScoped. In this version of the API @Agent is
        // not a stereotype, so the default has to be added here.
        boolean scoped = event.getAnnotatedType().getAnnotations().stream()
                .anyMatch(annotation -> beanManager.isScope(annotation.annotationType())
                        || beanManager.isNormalScope(annotation.annotationType()));
        if (!scoped) {
            event.configureAnnotatedType().add(WorkflowScopedLiteral.INSTANCE);
        }

        // Energeia delivers the triggering event itself. Without @Observes, CDI would call the
        // trigger directly, outside any workflow context.
        event.configureAnnotatedType()
                .filterMethods(method -> method.isAnnotationPresent(Trigger.class))
                .forEach(method -> method.params().forEach(param -> param.remove(
                        annotation -> annotation instanceof Observes || annotation instanceof ObservesAsync)));
    }

    /** Notes whether the application brings its own {@code LargeLanguageModel}, such as a test double. */
    <T> void detectApplicationModel(@Observes ProcessBean<T> event) {
        if (event.getBean().getTypes().contains(LargeLanguageModel.class)) {
            applicationModel = true;
        }
    }

    <T> void checkAgentBean(@Observes ProcessManagedBean<T> event) {
        AgentModel model = agents.get(event.getAnnotatedBeanClass().getJavaClass());
        if (model == null) {
            return;
        }
        Class<? extends Annotation> scope = event.getBean().getScope();
        if (scope != WorkflowScoped.class && scope != ApplicationScoped.class) {
            problems.add(model.agentClass().getName() + " has scope @" + scope.getSimpleName()
                    + "; an agent must be @WorkflowScoped or @ApplicationScoped");
            return;
        }
        if (scope == WorkflowScoped.class && !model.generalObservers().isEmpty()) {
            problems.add(model.agentClass().getName()
                    + " is @WorkflowScoped and may observe events only through its @Trigger method, but "
                    + names(model.generalObservers()) + " observe events too; make the agent @ApplicationScoped");
            return;
        }
        model.bean(event.getBean());
    }

    void afterBeanDiscovery(@Observes AfterBeanDiscovery event, BeanManager beanManager) {
        event.addContext(new WorkflowContext());

        chatModels = new ChatModels(beanManager, Thread.currentThread().getContextClassLoader());
        if (applicationModel) {
            LOG.info("The application provides its own LargeLanguageModel bean; Energeia's facade is not registered");
        } else {
            LargeLanguageModel llm = new LargeLanguageModelFacade(chatModels);
            event.addBean()
                    .beanClass(LargeLanguageModelFacade.class)
                    .types(LargeLanguageModel.class, Object.class)
                    .scope(Dependent.class)
                    .createWith(context -> llm);
        }

        WorkflowEngine engine = new WorkflowEngine(beanManager);
        for (AgentModel agent : agents.values()) {
            if (agent.bean() == null) {
                continue; // vetoed, or rejected above
            }
            try {
                registerTrigger(event, beanManager, engine, agent);
            } catch (DefinitionException e) {
                problems.add(e.getMessage());
            }
        }
    }

    /**
     * Reports every rule an agent breaks as a deployment problem: the specification calls them
     * deployment errors, so the deployment fails with a {@link DeploymentException}.
     */
    void afterDeploymentValidation(@Observes AfterDeploymentValidation event) {
        if (!problems.isEmpty()) {
            problems.forEach(problem -> event.addDeploymentProblem(new DeploymentException(problem)));
            return;
        }
        long count = agents.values().stream().filter(agent -> agent.bean() != null).count();
        if (count > 0) {
            LOG.info(() -> "Eclipse Energeia registered " + count + " agent(s): "
                    + agents.values().stream()
                            .filter(agent -> agent.bean() != null)
                            .map(AgentModel::name)
                            .collect(Collectors.joining(", ")));
        }
    }

    void beforeShutdown(@Observes BeforeShutdown event) {
        if (chatModels != null) {
            chatModels.close();
        }
    }

    /**
     * @return the agents of the application, for tooling and tests
     */
    public Collection<AgentModel> agents() {
        return agents.values().stream().filter(agent -> agent.bean() != null).toList();
    }

    private static void registerTrigger(
            AfterBeanDiscovery event, BeanManager beanManager, WorkflowEngine engine, AgentModel agent) {
        Method trigger = agent.trigger().method();
        Parameter parameter = trigger.getParameters()[eventIndex(beanManager, agent)];

        Set<Annotation> qualifiers = Arrays.stream(parameter.getAnnotations())
                .filter(annotation -> beanManager.isQualifier(annotation.annotationType()))
                .collect(Collectors.toSet());
        Observes observes = parameter.getAnnotation(Observes.class);
        Priority priority = parameter.getAnnotation(Priority.class);

        event.addObserverMethod(new TriggerObserver(
                agent,
                engine,
                parameter.getParameterizedType(),
                qualifiers,
                observes == null ? TransactionPhase.IN_PROGRESS : observes.during(),
                priority == null ? ObserverMethod.DEFAULT_PRIORITY : priority.value(),
                parameter.isAnnotationPresent(ObservesAsync.class)));
    }

    /**
     * The trigger's event parameter. When the trigger has no {@code @Observes} parameter and more
     * than one parameter could be the event, the event is the one CDI cannot inject.
     */
    private static int eventIndex(BeanManager beanManager, AgentModel agent) {
        if (agent.eventCandidates().isEmpty()) {
            return agent.trigger().eventIndex();
        }
        Parameter[] parameters = agent.trigger().method().getParameters();
        List<Integer> events = new ArrayList<>();
        for (int candidate : agent.eventCandidates()) {
            Parameter parameter = parameters[candidate];
            Annotation[] qualifiers = Arrays.stream(parameter.getAnnotations())
                    .filter(annotation -> beanManager.isQualifier(annotation.annotationType()))
                    .toArray(Annotation[]::new);
            if (beanManager.getBeans(parameter.getParameterizedType(), qualifiers).isEmpty()) {
                events.add(candidate);
            }
        }
        if (events.size() != 1) {
            throw new DefinitionException(agent.trigger() + " must declare exactly one event parameter; annotate it "
                    + "with @Observes when other parameters are not CDI beans either");
        }
        agent.trigger().eventIndex(events.get(0));
        return events.get(0);
    }

    private static String names(List<Method> methods) {
        return methods.stream().map(Method::getName).toList().toString();
    }
}
