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

import java.util.stream.Collectors;

import org.eclipse.energeia.spi.ChatModel;
import org.eclipse.energeia.spi.ChatRequest;
import org.eclipse.energeia.spi.Exchange;

/**
 * The deterministic model the Jakarta Agentic AI TCK requires ("Additional Certification
 * Requirements"), selected with {@code energeia.llm.provider=tck}:
 * <ol>
 *   <li>a rendered prompt containing {@value #FAIL} fails,</li>
 *   <li>a rendered prompt equal to {@value #HISTORY} returns the prompts sent earlier in the
 *       conversation, one per line, history requests excluded,</li>
 *   <li>any other prompt is echoed verbatim, followed by a newline and the structured context
 *       if one was passed.</li>
 * </ol>
 * Only the transport is substituted; everything the TCK asserts runs through Energeia's production
 * facade.
 */
public final class TckChatModel implements ChatModel {

    /** The provider name. */
    public static final String NAME = "tck";

    static final String FAIL = "[tck:fail]";
    static final String HISTORY = "[tck:history]";

    @Override
    public String chat(ChatRequest request) {
        String prompt = request.prompt();
        if (prompt.contains(FAIL)) {
            throw new LLMException("The TCK model failed the prompt as requested");
        }
        if (prompt.equals(HISTORY)) {
            return request.history().stream()
                    .map(Exchange::prompt)
                    .filter(p -> !p.equals(HISTORY))
                    .collect(Collectors.joining("\n"));
        }
        return request.context() == null ? prompt : prompt + "\n" + request.context();
    }
}
