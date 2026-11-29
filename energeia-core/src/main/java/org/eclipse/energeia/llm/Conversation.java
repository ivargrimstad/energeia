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

import java.util.ArrayList;
import java.util.List;

import org.eclipse.energeia.spi.Exchange;

/**
 * The conversational state of one workflow context: the exchanges completed so far.
 */
final class Conversation {

    private final List<Exchange> exchanges = new ArrayList<>();

    List<Exchange> exchanges() {
        return List.copyOf(exchanges);
    }

    void add(Exchange exchange) {
        exchanges.add(exchange);
    }
}
