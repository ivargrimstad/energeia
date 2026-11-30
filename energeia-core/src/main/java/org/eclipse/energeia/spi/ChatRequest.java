/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia.spi;

import java.util.List;

/**
 * One call to a {@link ChatModel}.
 *
 * @param history the exchanges already completed in the current workflow's conversation, oldest
 *        first; empty outside a workflow
 * @param prompt the rendered prompt, with every {@code {}} placeholder already replaced by the text
 *        of its parameter: plain text for a value JSON Binding maps to a JSON string, number or
 *        boolean, its JSON Binding serialization otherwise
 * @param context the text of the single structured-context parameter given with a prompt that
 *        has no placeholder, converted the same way, or {@code null}. Providers must send it to
 *        the model with the prompt.
 * @param responseType the type the caller will deserialize the reply into, or {@code null} when the
 *        caller wants plain text. Providers use it to ask the model for JSON.
 */
public record ChatRequest(List<Exchange> history, String prompt, String context, Class<?> responseType) {

    public ChatRequest {
        history = List.copyOf(history);
    }

    /**
     * @return whether the caller expects a JSON reply that it will deserialize
     */
    public boolean expectsJson() {
        return responseType != null && responseType != String.class;
    }
}
