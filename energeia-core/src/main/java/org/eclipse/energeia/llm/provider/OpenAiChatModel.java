/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia.llm.provider;

import jakarta.ai.agent.LLMException;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.eclipse.energeia.spi.ChatModel;
import org.eclipse.energeia.spi.ChatRequest;
import org.eclipse.energeia.spi.Exchange;
import org.eclipse.energeia.spi.ModelSettings;

/**
 * A model behind an OpenAI-compatible Chat Completions endpoint: OpenAI itself, Ollama, vLLM, LM
 * Studio and many hosted gateways.
 * <p>
 * Settings ({@code energeia.llm.*}): {@code model} (required), {@code base-url}, {@code api-key}
 * (falls back to {@code OPENAI_API_KEY} for {@value #OPENAI}), {@code system},
 * {@code temperature}, {@code max-tokens} and {@code timeout} in seconds.
 */
public final class OpenAiChatModel implements ChatModel, AutoCloseable {

    /** Provider name for OpenAI. */
    public static final String OPENAI = "openai";

    /** Provider name for Ollama's OpenAI-compatible endpoint. */
    public static final String OLLAMA = "ollama";

    private final String endpoint;
    private final String apiKey;
    private final String model;
    private final String system;
    private final String temperature;
    private final String maxTokens;
    private final RestJsonClient client;

    private OpenAiChatModel(String name, ModelSettings settings, String defaultBaseUrl, String apiKey) {
        this.endpoint = trimSlash(settings.get("base-url", defaultBaseUrl)) + "/chat/completions";
        this.apiKey = apiKey;
        this.model = settings.require("model");
        this.system = settings.get("system").orElse(null);
        this.temperature = settings.get("temperature").orElse(null);
        this.maxTokens = settings.get("max-tokens").orElse(null);
        this.client = new RestJsonClient(name, Duration.ofSeconds(Long.parseLong(settings.get("timeout", "300"))));
    }

    /** OpenAI; requires an API key. */
    public static OpenAiChatModel openAi(ModelSettings settings) {
        String key = settings.get("api-key").or(() -> env("OPENAI_API_KEY")).orElseThrow(() ->
                new IllegalStateException(ModelSettings.PREFIX + "api-key (or OPENAI_API_KEY) is not configured"));
        return new OpenAiChatModel(OPENAI, settings, "https://api.openai.com/v1", key);
    }

    /** Ollama, by default on localhost; no API key needed. */
    public static OpenAiChatModel ollama(ModelSettings settings) {
        return new OpenAiChatModel(OLLAMA, settings, "http://localhost:11434/v1", settings.get("api-key").orElse(null));
    }

    @Override
    public String chat(ChatRequest request) {
        JsonArrayBuilder messages = Json.createArrayBuilder();
        String systemPrompt = systemPrompt(request);
        if (systemPrompt != null) {
            messages.add(message("system", systemPrompt));
        }
        for (Exchange exchange : request.history()) {
            messages.add(message("user", JsonInstruction.userContent(exchange.prompt(), exchange.context())));
            messages.add(message("assistant", exchange.response()));
        }
        messages.add(message("user", JsonInstruction.userContent(request.prompt(), request.context())));

        JsonObjectBuilder body = Json.createObjectBuilder().add("model", model).add("messages", messages);
        if (temperature != null) {
            body.add("temperature", Double.parseDouble(temperature));
        }
        if (maxTokens != null) {
            body.add("max_tokens", Integer.parseInt(maxTokens));
        }

        Map<String, String> headers = new LinkedHashMap<>();
        if (apiKey != null) {
            headers.put("Authorization", "Bearer " + apiKey);
        }
        JsonObject reply = client.post(endpoint, headers, body.build());

        JsonArray choices = reply.getJsonArray("choices");
        if (choices == null || choices.isEmpty()) {
            throw new LLMException("The model returned no choices: " + reply);
        }
        JsonObject choice = choices.getJsonObject(0);
        if ("content_filter".equals(choice.getString("finish_reason", null))) {
            throw new LLMException("The model declined to answer (content filter)");
        }
        JsonObject message = choice.getJsonObject("message");
        if (message == null || message.isNull("content") || message.get("content").getValueType() != JsonValue.ValueType.STRING) {
            throw new LLMException("The model returned no text content: " + reply);
        }
        return message.getString("content");
    }

    @Override
    public void close() {
        client.close();
    }

    private String systemPrompt(ChatRequest request) {
        if (!request.expectsJson()) {
            return system;
        }
        String json = JsonInstruction.of(request);
        return system == null ? json : system + "\n\n" + json;
    }

    private static JsonObject message(String role, String content) {
        return Json.createObjectBuilder().add("role", role).add("content", content).build();
    }

    static String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    static java.util.Optional<String> env(String name) {
        return java.util.Optional.ofNullable(System.getenv(name)).filter(v -> !v.isBlank());
    }
}
