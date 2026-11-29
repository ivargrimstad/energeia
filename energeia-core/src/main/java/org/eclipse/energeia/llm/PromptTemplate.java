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

import java.util.function.Function;

/**
 * Renders a prompt with positional {@code {}} placeholders, following the rules of
 * {@code LargeLanguageModel}: each placeholder takes the JSON Binding serialization of its
 * parameter, the number of parameters must equal the number of placeholders, and a prompt without
 * placeholders accepts at most one parameter, which becomes structured context. Only the exact
 * token {@code {}} is a placeholder.
 */
final class PromptTemplate {

    /**
     * @param prompt the rendered prompt
     * @param context the serialized structured context, or {@code null}
     */
    record Rendered(String prompt, String context) {}

    private PromptTemplate() {}

    /**
     * @param serializer serializes one parameter to JSON, throwing {@link IllegalArgumentException}
     *        if it cannot
     * @throws IllegalArgumentException if the parameters do not fit the placeholders
     */
    static Rendered render(String prompt, Object[] parameters, Function<Object, String> serializer) {
        Object[] params = parameters == null ? new Object[0] : parameters;
        int placeholders = count(prompt);
        if (placeholders == 0) {
            if (params.length > 1) {
                throw new IllegalArgumentException("The prompt has no {} placeholder, so it accepts at most one "
                        + "parameter as structured context, but " + params.length + " were given");
            }
            return new Rendered(prompt, params.length == 1 ? serializer.apply(params[0]) : null);
        }
        if (params.length != placeholders) {
            throw new IllegalArgumentException("The prompt has " + placeholders + " {} placeholder(s) but "
                    + params.length + " parameter(s) were given");
        }
        StringBuilder rendered = new StringBuilder(prompt.length() + 32 * params.length);
        int from = 0;
        int index = 0;
        for (int at = prompt.indexOf("{}"); at >= 0; at = prompt.indexOf("{}", at + 2)) {
            rendered.append(prompt, from, at).append(serializer.apply(params[index++]));
            from = at + 2;
        }
        rendered.append(prompt, from, prompt.length());
        return new Rendered(rendered.toString(), null);
    }

    static int count(String prompt) {
        int count = 0;
        for (int at = prompt.indexOf("{}"); at >= 0; at = prompt.indexOf("{}", at + 2)) {
            count++;
        }
        return count;
    }
}
