/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia.tck;

import jakarta.enterprise.inject.spi.DefinitionException;
import jakarta.enterprise.inject.spi.DeploymentException;

import org.jboss.arquillian.container.spi.client.container.DeploymentExceptionTransformer;

/**
 * Restores the CDI exception type of a failed deployment. The remote GlassFish adapter reports a
 * failed deployment as Arquillian's own exception with the server's message as text, so
 * {@code @ShouldThrowException(DeploymentException.class)} could never match. GlassFish prefixes the
 * message with "CDI deployment failure:" or "CDI definition failure:", which this maps back to
 * {@link DeploymentException} and {@link DefinitionException}, as GlassFish's own CDI TCK runner
 * does.
 */
public class GlassFishDeploymentExceptionTransformer implements DeploymentExceptionTransformer {

    @Override
    public Throwable transform(Throwable exception) {
        for (Throwable t = exception; t != null; t = t.getCause()) {
            if (t instanceof DeploymentException || t instanceof DefinitionException) {
                return t;
            }
            String message = t.getMessage();
            if (message != null && message.contains("CDI deployment failure:")) {
                return new DeploymentException(message, exception);
            }
            if (message != null && message.contains("CDI definition failure:")) {
                return new DefinitionException(message, exception);
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return exception;
    }
}
