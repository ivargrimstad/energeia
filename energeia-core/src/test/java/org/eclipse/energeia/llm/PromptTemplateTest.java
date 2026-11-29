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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.function.Function;

import org.junit.jupiter.api.Test;

class PromptTemplateTest {

    private static final Function<Object, String> QUOTE = value -> "\"" + value + "\"";

    @Test
    void substitutesPlaceholdersInOrder() {
        PromptTemplate.Rendered rendered = PromptTemplate.render("{} and {}", new Object[] {"a", "b"}, QUOTE);
        assertEquals("\"a\" and \"b\"", rendered.prompt());
        assertNull(rendered.context());
    }

    @Test
    void placeholdersInsideJsonAreFound() {
        assertEquals("{\"name\":\"Bob\",\"age\":\"25\"}",
                PromptTemplate.render("{\"name\":{},\"age\":{}}", new Object[] {"Bob", 25}, QUOTE).prompt());
    }

    @Test
    void substitutedValuesAreNotRescanned() {
        assertEquals("\"{}\" x", PromptTemplate.render("{} x", new Object[] {"{}"}, QUOTE).prompt());
    }

    @Test
    void lookAlikeTokensStayLiteral() {
        assertEquals("{name} { } {{x}}", PromptTemplate.render("{name} { } {{x}}", new Object[0], QUOTE).prompt());
    }

    @Test
    void singleParameterWithoutPlaceholderIsContext() {
        PromptTemplate.Rendered rendered = PromptTemplate.render("Analyze", new Object[] {"x"}, QUOTE);
        assertEquals("Analyze", rendered.prompt());
        assertEquals("\"x\"", rendered.context());
    }

    @Test
    void arityMismatchIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> PromptTemplate.render("{}", new Object[] {"a", "b"}, QUOTE));
        assertThrows(IllegalArgumentException.class, () -> PromptTemplate.render("{} {}", new Object[] {"a"}, QUOTE));
        assertThrows(IllegalArgumentException.class, () -> PromptTemplate.render("none", new Object[] {"a", "b"}, QUOTE));
    }

    @Test
    void codeFencesAreStripped() {
        assertEquals("{\"a\":1}", JsonSupport.stripCodeFence("```json\n{\"a\":1}\n```"));
        assertEquals("{\"a\":1}", JsonSupport.stripCodeFence(" {\"a\":1} "));
    }
}
