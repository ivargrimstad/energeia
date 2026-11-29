/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia.llm;

import jakarta.ai.agent.LLMException;
import jakarta.ai.agent.LargeLanguageModel;

import java.util.List;

import org.eclipse.energeia.spi.ChatModel;
import org.eclipse.energeia.spi.ChatRequest;
import org.eclipse.energeia.spi.Exchange;
import org.eclipse.energeia.workflow.Workflow;

/**
 * Energeia's {@link LargeLanguageModel}. It renders prompts, converts with JSON Binding, maps
 * failures to the specification's exceptions and keeps a conversation per workflow context, then
 * delegates the call itself to the application's {@link ChatModel}.
 * <p>
 * One instance serves the whole application. Conversational state lives in the workflow active on
 * the calling thread, so workflows never see each other's turns, also when they share an
 * {@code @ApplicationScoped} agent. Outside a workflow every call starts a fresh conversation.
 */
public final class LargeLanguageModelFacade implements LargeLanguageModel {

    private final ChatModels models;
    private final JsonSupport json = new JsonSupport();

    public LargeLanguageModelFacade(ChatModels models) {
        this.models = models;
    }

    @Override
    public String query(String prompt) {
        requirePrompt(prompt);
        return send(prompt, null, null);
    }

    @Override
    public <T> T query(String prompt, Class<T> resultType) {
        requirePrompt(prompt);
        requireResultType(resultType);
        return json.deserialize(send(prompt, null, resultType), resultType);
    }

    @Override
    public String query(String prompt, Object... parameters) {
        requirePrompt(prompt);
        PromptTemplate.Rendered rendered = PromptTemplate.render(prompt, parameters, json::serialize);
        return send(rendered.prompt(), rendered.context(), null);
    }

    @Override
    public <T> T query(String prompt, Class<T> resultType, Object... parameters) {
        requirePrompt(prompt);
        requireResultType(resultType);
        PromptTemplate.Rendered rendered = PromptTemplate.render(prompt, parameters, json::serialize);
        return json.deserialize(send(rendered.prompt(), rendered.context(), resultType), resultType);
    }

    @Override
    public <T> T unwrap(Class<T> implClass) {
        if (implClass == null) {
            throw new IllegalArgumentException("The class to unwrap to must not be null");
        }
        if (implClass.isInstance(this)) {
            return implClass.cast(this);
        }
        ChatModel model;
        try {
            model = models.get();
        } catch (LLMException e) {
            throw new IllegalArgumentException("Cannot unwrap to " + implClass.getName() + ": " + e.getMessage(), e);
        }
        if (implClass.isInstance(model)) {
            return implClass.cast(model);
        }
        return model.unwrap(implClass);
    }

    private String send(String prompt, String context, Class<?> resultType) {
        ChatModel model = models.get();
        Workflow workflow = Workflow.current();
        if (workflow == null) {
            return call(model, new ChatRequest(List.of(), prompt, context, resultType));
        }
        Conversation conversation = workflow.attribute(Conversation.class, Conversation::new);
        // One call at a time per conversation keeps the turns in a consistent order.
        synchronized (conversation) {
            String reply = call(model, new ChatRequest(conversation.exchanges(), prompt, context, resultType));
            conversation.add(new Exchange(prompt, context, reply));
            return reply;
        }
    }

    private static String call(ChatModel model, ChatRequest request) {
        String reply;
        try {
            reply = model.chat(request);
        } catch (LLMException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new LLMException("The language model failed: " + e.getMessage(), e);
        }
        if (reply == null) {
            throw new LLMException("The language model returned no reply");
        }
        return reply;
    }

    private static void requirePrompt(String prompt) {
        if (prompt == null) {
            throw new IllegalArgumentException("The prompt must not be null");
        }
    }

    private static void requireResultType(Class<?> resultType) {
        if (resultType == null) {
            throw new IllegalArgumentException("The result type must not be null");
        }
    }
}
