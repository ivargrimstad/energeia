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
import java.util.Set;

import org.eclipse.energeia.spi.ChatModel;
import org.eclipse.energeia.spi.ChatRequest;
import org.eclipse.energeia.spi.Exchange;
import org.eclipse.energeia.spi.ModelSettings;

/**
 * Claude through the Anthropic Messages API ({@code POST /v1/messages}, API version
 * {@value #API_VERSION}).
 * <p>
 * Settings ({@code energeia.llm.*}): {@code api-key} (falls back to {@code ANTHROPIC_API_KEY}),
 * {@code model} (default {@value #DEFAULT_MODEL}), {@code max-tokens} (default 16000),
 * {@code system}, {@code effort} ({@code low} to {@code max}), {@code fallbacks}
 * ({@code default} or {@code none}), {@code base-url} and {@code timeout} in seconds.
 * <p>
 * Sampling parameters are not sent: API version {@value #API_VERSION} rejects them. Earlier turns
 * are replayed as text only, which the API accepts.
 */
public final class AnthropicChatModel implements ChatModel, AutoCloseable {

    /** The provider name. */
    public static final String NAME = "anthropic";

    static final String API_VERSION = "2026-10-21";
    static final String DEFAULT_MODEL = "claude-opus-5-5";
    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";

    /** Models that accept {@code "fallbacks": "default"} when a safety classifier refuses. */
    private static final Set<String> FALLBACK_MODELS =
            Set.of("claude-fable-5-2", "claude-fable-5-1", "claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5");

    private final String endpoint;
    private final String apiKey;
    private final String model;
    private final int maxTokens;
    private final String system;
    private final String effort;
    private final boolean fallbacks;
    private final RestJsonClient client;

    public AnthropicChatModel(ModelSettings settings) {
        this.endpoint = OpenAiChatModel.trimSlash(settings.get("base-url", "https://api.anthropic.com")) + "/v1/messages";
        this.apiKey = settings.get("api-key").or(() -> OpenAiChatModel.env("ANTHROPIC_API_KEY")).orElseThrow(() ->
                new IllegalStateException(ModelSettings.PREFIX + "api-key (or ANTHROPIC_API_KEY) is not configured"));
        this.model = settings.get("model", DEFAULT_MODEL);
        this.maxTokens = Integer.parseInt(settings.get("max-tokens", "16000"));
        this.system = settings.get("system").orElse(null);
        this.effort = settings.get("effort").orElse(null);
        String fallbackSetting = settings.get("fallbacks", FALLBACK_MODELS.contains(model) ? "default" : "none");
        this.fallbacks = !"none".equalsIgnoreCase(fallbackSetting);
        this.client = new RestJsonClient(NAME, Duration.ofSeconds(Long.parseLong(settings.get("timeout", "600"))));
    }

    @Override
    public String chat(ChatRequest request) {
        JsonArrayBuilder messages = Json.createArrayBuilder();
        for (Exchange exchange : request.history()) {
            messages.add(message("user", JsonInstruction.userContent(exchange.prompt(), exchange.context())));
            messages.add(message("assistant", exchange.response()));
        }
        messages.add(message("user", JsonInstruction.userContent(request.prompt(), request.context())));

        JsonObjectBuilder body = Json.createObjectBuilder()
                .add("model", model)
                .add("max_tokens", maxTokens)
                .add("messages", messages);
        String systemPrompt = systemPrompt(request);
        if (systemPrompt != null) {
            body.add("system", systemPrompt);
        }
        if (effort != null) {
            body.add("output_config", Json.createObjectBuilder().add("effort", effort));
        }

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("x-api-key", apiKey);
        headers.put("anthropic-version", API_VERSION);
        if (fallbacks) {
            headers.put("anthropic-beta", FALLBACK_BETA);
            body.add("fallbacks", "default");
        }

        JsonObject reply = client.post(endpoint, headers, body.build());

        String stopReason = reply.getString("stop_reason", "");
        if ("refusal".equals(stopReason)) {
            JsonObject details = reply.containsKey("stop_details") && !reply.isNull("stop_details")
                    ? reply.getJsonObject("stop_details")
                    : null;
            String category = details == null || details.isNull("category") ? "unspecified" : details.getString("category", "unspecified");
            throw new LLMException("The model declined to answer (refusal, category " + category + ")");
        }
        StringBuilder text = new StringBuilder();
        JsonArray content = reply.getJsonArray("content");
        if (content != null) {
            for (JsonValue block : content) {
                JsonObject object = block.asJsonObject();
                if ("text".equals(object.getString("type", ""))) {
                    text.append(object.getString("text", ""));
                }
            }
        }
        if (text.isEmpty()) {
            throw new LLMException("The model returned no text (stop reason " + stopReason + ")");
        }
        return text.toString();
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
}
