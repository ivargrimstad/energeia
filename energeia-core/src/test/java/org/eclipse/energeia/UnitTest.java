/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.ai.agent.LLMException;

import java.util.List;

import org.eclipse.energeia.llm.provider.TckChatModel;
import org.eclipse.energeia.spi.ChatRequest;
import org.eclipse.energeia.spi.Exchange;
import org.junit.jupiter.api.Test;

/**
 * Container-free tests of the TCK model; the facade's prompt rules are covered through Weld in
 * {@link WorkflowTest} and by the TCK.
 */
class UnitTest {

    private final TckChatModel tck = new TckChatModel();

    @Test
    void tckModelEchoesFailsAndReportsHistory() {
        assertEquals("hi", tck.chat(new ChatRequest(List.of(), "hi", null, null)));
        assertEquals("hi\nctx", tck.chat(new ChatRequest(List.of(), "hi", "ctx", null)));
        assertThrows(LLMException.class, () -> tck.chat(new ChatRequest(List.of(), "x [tck:fail] y", null, null)));
        List<Exchange> history = List.of(
                new Exchange("one", null, "one"),
                new Exchange("[tck:history]", null, "one"),
                new Exchange("two", "{}", "two"));
        assertEquals("one\ntwo", tck.chat(new ChatRequest(history, "[tck:history]", null, null)));
        assertEquals("", tck.chat(new ChatRequest(List.of(), "[tck:history]", null, null)));
    }
}
