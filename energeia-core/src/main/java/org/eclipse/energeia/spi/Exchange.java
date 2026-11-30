/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia.spi;

/**
 * A completed turn of a conversation.
 *
 * @param prompt the rendered prompt that was sent
 * @param context the text of the structured context sent with it, or {@code null}
 * @param response the model's reply
 */
public record Exchange(String prompt, String context, String response) {}
