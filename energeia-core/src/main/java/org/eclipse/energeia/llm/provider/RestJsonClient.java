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
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.io.StringReader;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Posts JSON to a model provider with the Jakarta REST client API. Bodies are written and read as
 * strings and parsed with JSON-P, so no particular entity provider has to be registered.
 */
final class RestJsonClient implements AutoCloseable {

    private final String provider;
    private final Client client;

    RestJsonClient(String provider, Duration timeout) {
        this.provider = provider;
        this.client = ClientBuilder.newBuilder()
                .connectTimeout(Math.min(timeout.toSeconds(), 30), TimeUnit.SECONDS)
                .readTimeout(timeout.toSeconds(), TimeUnit.SECONDS)
                .build();
    }

    /**
     * @throws LLMException if the request fails, the status is not 2xx or the reply is not a JSON object
     */
    JsonObject post(String uri, Map<String, String> headers, JsonObject body) {
        Invocation.Builder request = client.target(uri).request(MediaType.APPLICATION_JSON_TYPE);
        headers.forEach(request::header);
        String reply;
        int status;
        try (Response response = request.post(Entity.entity(body.toString(), MediaType.APPLICATION_JSON_TYPE))) {
            status = response.getStatus();
            reply = response.hasEntity() ? response.readEntity(String.class) : "";
        } catch (ProcessingException e) {
            throw new LLMException(provider + " request to " + uri + " failed: " + e.getMessage(), e);
        }
        if (status / 100 != 2) {
            throw new LLMException(provider + " returned HTTP " + status + ": " + abbreviate(reply));
        }
        try (JsonReader reader = Json.createReader(new StringReader(reply))) {
            return reader.readObject();
        } catch (RuntimeException e) {
            throw new LLMException(provider + " returned a reply that is not a JSON object: " + abbreviate(reply), e);
        }
    }

    @Override
    public void close() {
        client.close();
    }

    private static String abbreviate(String text) {
        return text.length() <= 1000 ? text : text.substring(0, 1000) + "...";
    }
}
