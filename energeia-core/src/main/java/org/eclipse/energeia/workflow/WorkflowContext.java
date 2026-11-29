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

import jakarta.ai.agent.WorkflowScoped;
import jakarta.enterprise.context.ContextNotActiveException;
import jakarta.enterprise.context.spi.AlterableContext;
import jakarta.enterprise.context.spi.Contextual;
import jakarta.enterprise.context.spi.CreationalContext;

import java.lang.annotation.Annotation;

/**
 * The CDI context for {@link WorkflowScoped}. It is active on a thread while a workflow runs on it,
 * and each workflow keeps its own instances, which are destroyed when the workflow ends.
 */
public final class WorkflowContext implements AlterableContext {

    @Override
    public Class<? extends Annotation> getScope() {
        return WorkflowScoped.class;
    }

    @Override
    public <T> T get(Contextual<T> contextual, CreationalContext<T> creationalContext) {
        return active().get(contextual, creationalContext);
    }

    @Override
    public <T> T get(Contextual<T> contextual) {
        return active().get(contextual);
    }

    @Override
    public boolean isActive() {
        return Workflow.current() != null;
    }

    @Override
    public void destroy(Contextual<?> contextual) {
        active().destroy(contextual);
    }

    private static Workflow active() {
        Workflow workflow = Workflow.current();
        if (workflow == null) {
            throw new ContextNotActiveException(
                    "No workflow is active on this thread; @WorkflowScoped beans exist only while an agent workflow runs");
        }
        return workflow;
    }
}
