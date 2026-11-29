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

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.stream.Collectors;

import org.eclipse.energeia.spi.ChatRequest;

/**
 * The instruction providers add to the system prompt when the caller deserializes the reply, so the
 * model answers with bare JSON.
 */
final class JsonInstruction {

    private JsonInstruction() {}

    static String of(ChatRequest request) {
        Class<?> type = request.responseType();
        StringBuilder text = new StringBuilder("Respond with a single JSON value and nothing else: no Markdown code "
                + "fence, no commentary. The reply is deserialized into the Java type ").append(type.getSimpleName());
        if (type.isRecord()) {
            text.append(", a JSON object with the members ")
                    .append(Arrays.stream(type.getRecordComponents())
                            .map(JsonInstruction::describe)
                            .collect(Collectors.joining(", ", "{", "}")));
        }
        return text.append('.').toString();
    }

    private static String describe(RecordComponent component) {
        return "\"" + component.getName() + "\": " + component.getGenericType().getTypeName().replaceAll("[\\w.]+\\.", "");
    }

    /** The user message: the rendered prompt, followed by the structured context if there is one. */
    static String userContent(String prompt, String context) {
        return context == null ? prompt : prompt + "\n\nContext (JSON):\n" + context;
    }
}
