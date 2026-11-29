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

import java.util.Optional;

/**
 * The {@code energeia.llm.*} configuration of an application. Keys are given without the
 * prefix, for example {@code model} for {@code energeia.llm.model}.
 */
public interface ModelSettings {

    /** The common prefix of every key. */
    String PREFIX = "energeia.llm.";

    /**
     * @param key the key without the {@value #PREFIX} prefix
     * @return the configured value, if any and not blank
     */
    Optional<String> get(String key);

    /**
     * @param key the key without the prefix
     * @param defaultValue returned when the key is not configured
     * @return the configured value or the default
     */
    default String get(String key, String defaultValue) {
        return get(key).orElse(defaultValue);
    }

    /**
     * @param key the key without the prefix
     * @return the configured value
     * @throws IllegalStateException if the key is not configured
     */
    default String require(String key) {
        return get(key).orElseThrow(() -> new IllegalStateException(PREFIX + key + " is not configured"));
    }
}
