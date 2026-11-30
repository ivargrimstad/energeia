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
import jakarta.json.Json;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;

import java.io.StringReader;
import java.lang.reflect.Type;

/**
 * Jakarta JSON Binding for prompt parameters and typed responses.
 */
final class JsonSupport {

    private volatile Jsonb jsonb;

    /**
     * The text a prompt parameter is sent as. A value that JSON Binding maps to a JSON string,
     * number or boolean becomes that value's text, without quotes or escapes; anything else, such
     * as a domain object, collection or map, becomes its JSON Binding serialization.
     *
     * @throws IllegalArgumentException if the value cannot be serialized
     */
    String text(Object value) {
        String json = serialize(value);
        JsonValue parsed;
        try (JsonReader reader = Json.createReader(new StringReader(json))) {
            parsed = reader.readValue();
        } catch (RuntimeException e) {
            return json; // not a single JSON value; send the serialization as it is
        }
        return switch (parsed.getValueType()) {
            case STRING -> ((JsonString) parsed).getString();
            case NUMBER, TRUE, FALSE -> parsed.toString();
            default -> json;
        };
    }

    /**
     * @throws IllegalArgumentException if the value cannot be serialized
     */
    String serialize(Object value) {
        try {
            return jsonb().toJson(value);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Cannot serialize parameter of type "
                    + (value == null ? "null" : value.getClass().getName()) + " with JSON Binding: " + e.getMessage(), e);
        }
    }

    /**
     * Converts a model reply to the requested type. {@code String} receives the reply as is; anything
     * else is deserialized from JSON, ignoring a Markdown code fence around it.
     *
     * @throws LLMException if the reply cannot be converted
     */
    <T> T deserialize(String reply, Class<T> type) {
        if (type == String.class) {
            return type.cast(reply);
        }
        String json = stripCodeFence(reply);
        try {
            Object value = jsonb().fromJson(json, (Type) type);
            if (value == null && !"null".equals(json.strip())) {
                throw new LLMException("The model's reply is not a JSON value of type " + type.getName());
            }
            return cast(type, value);
        } catch (LLMException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new LLMException("Cannot convert the model's reply to " + type.getName() + ": " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Class<T> type, Object value) {
        return (T) value; // primitive classes cannot cast their boxed values
    }

    static String stripCodeFence(String reply) {
        String text = reply.strip();
        if (!text.startsWith("```")) {
            return text;
        }
        int firstLineEnd = text.indexOf('\n');
        int closing = text.lastIndexOf("```");
        if (firstLineEnd < 0 || closing <= firstLineEnd) {
            return text;
        }
        return text.substring(firstLineEnd + 1, closing).strip();
    }

    private Jsonb jsonb() {
        Jsonb current = jsonb;
        if (current == null) {
            synchronized (this) {
                current = jsonb;
                if (current == null) {
                    current = JsonbBuilder.create();
                    jsonb = current;
                }
            }
        }
        return current;
    }
}
