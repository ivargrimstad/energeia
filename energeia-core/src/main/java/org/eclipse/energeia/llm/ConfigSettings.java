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

import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.eclipse.energeia.spi.ModelSettings;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * {@link ModelSettings} read from MicroProfile Config for the application's class loader, so they
 * can come from {@code META-INF/microprofile-config.properties}, system properties, environment
 * variables (for example {@code ENERGEIA_LLM_PROVIDER}) or any other config source. Without a
 * MicroProfile Config implementation, system properties and environment variables are read
 * directly.
 */
final class ConfigSettings implements ModelSettings {

    private static final Logger LOG = Logger.getLogger(ConfigSettings.class.getName());

    private final Function<String, Optional<String>> source;

    private ConfigSettings(Function<String, Optional<String>> source) {
        this.source = source;
    }

    static ModelSettings forClassLoader(ClassLoader loader) {
        try {
            Config config = ConfigProvider.getConfig(loader);
            return new ConfigSettings(key -> config.getOptionalValue(key, String.class));
        } catch (LinkageError | RuntimeException e) {
            LOG.log(Level.FINE, "MicroProfile Config is unavailable; reading system properties and environment", e);
            return new ConfigSettings(ConfigSettings::systemOrEnvironment);
        }
    }

    @Override
    public Optional<String> get(String key) {
        return source.apply(PREFIX + key).map(String::strip).filter(value -> !value.isEmpty());
    }

    private static Optional<String> systemOrEnvironment(String key) {
        String value = System.getProperty(key);
        if (value == null) {
            value = System.getenv(key.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "_"));
        }
        return Optional.ofNullable(value);
    }
}
