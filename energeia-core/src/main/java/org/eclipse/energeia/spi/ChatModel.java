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

/**
 * The transport between Energeia's {@code LargeLanguageModel} facade and an actual model.
 * <p>
 * The facade does everything the specification defines (placeholder substitution, JSON Binding
 * conversion, exception mapping and per-workflow conversational state) and hands a fully
 * rendered {@link ChatRequest} to a {@code ChatModel}, which only has to send it to a model and
 * return the text of the reply.
 * <p>
 * An application selects its model in one of two ways:
 * <ul>
 *   <li>by providing a CDI bean of type {@code ChatModel}, which takes precedence, or</li>
 *   <li>by configuring {@code energeia.llm.provider} with the name of a built-in or
 *       {@link ChatModelFactory ServiceLoader-registered} provider.</li>
 * </ul>
 * Implementations must be thread-safe; one instance serves every workflow of an application.
 */
public interface ChatModel {

    /**
     * Sends the request to the model.
     *
     * @param request the rendered prompt, its optional structured context and the conversation so far
     * @return the text of the model's reply, never {@code null}
     * @throws jakarta.ai.agent.LLMException if the model cannot produce a reply; any other runtime
     *         exception is wrapped in an {@code LLMException} by the facade
     */
    String chat(ChatRequest request);

    /**
     * Gives access to a vendor-specific object, such as an SDK client, behind this model. Backs
     * {@code LargeLanguageModel.unwrap}.
     *
     * @param type the requested type
     * @param <T> the requested type
     * @return an instance of the requested type
     * @throws IllegalArgumentException if nothing of that type is available
     */
    default <T> T unwrap(Class<T> type) {
        if (type.isInstance(this)) {
            return type.cast(this);
        }
        throw new IllegalArgumentException(getClass().getName() + " cannot be unwrapped to " + type.getName());
    }
}
