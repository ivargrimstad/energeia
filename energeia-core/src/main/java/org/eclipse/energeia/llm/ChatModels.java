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

import jakarta.ai.agent.LLMException;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;

import java.util.List;
import java.util.Locale;
import java.util.ServiceLoader;
import java.util.logging.Logger;

import org.eclipse.energeia.llm.provider.AnthropicChatModel;
import org.eclipse.energeia.llm.provider.OpenAiChatModel;
import org.eclipse.energeia.llm.provider.TckChatModel;
import org.eclipse.energeia.spi.ChatModel;
import org.eclipse.energeia.spi.ChatModelFactory;
import org.eclipse.energeia.spi.ModelSettings;

/**
 * Selects the {@link ChatModel} of an application, once, on first use: a {@code ChatModel} CDI bean
 * if the application has one, otherwise the provider named by {@code energeia.llm.provider}.
 */
public final class ChatModels {

    private static final Logger LOG = Logger.getLogger(ChatModels.class.getName());

    private final BeanManager beanManager;
    private final ClassLoader applicationLoader;
    private volatile ChatModel model;
    private boolean createdByCdi;

    /**
     * @param beanManager the application's bean manager
     * @param applicationLoader the application's class loader, for configuration and
     *        {@link ChatModelFactory} discovery
     */
    public ChatModels(BeanManager beanManager, ClassLoader applicationLoader) {
        this.beanManager = beanManager;
        this.applicationLoader = applicationLoader;
    }

    /**
     * @throws LLMException if no model is configured or it cannot be created
     */
    ChatModel get() {
        ChatModel current = model;
        if (current == null) {
            synchronized (this) {
                current = model;
                if (current == null) {
                    current = select();
                    model = current;
                }
            }
        }
        return current;
    }

    /**
     * Closes a model Energeia created. A model that is a CDI bean is left to its container.
     */
    public synchronized void close() {
        if (model instanceof AutoCloseable closeable && !createdByCdi) {
            try {
                closeable.close();
            } catch (Exception e) {
                LOG.log(java.util.logging.Level.FINE, "Failed to close the language model", e);
            }
        }
        model = null;
    }

    private ChatModel select() {
        Bean<?> bean = beanManager.resolve(beanManager.getBeans(ChatModel.class));
        if (bean != null) {
            LOG.info("Using the application's ChatModel bean " + bean.getBeanClass().getName());
            createdByCdi = true;
            return (ChatModel) beanManager.getReference(bean, ChatModel.class, beanManager.createCreationalContext(bean));
        }
        ModelSettings settings = ConfigSettings.forClassLoader(applicationLoader);
        String provider = settings.get("provider").map(p -> p.toLowerCase(Locale.ROOT)).orElseThrow(() ->
                new LLMException("No language model is configured. Set " + ModelSettings.PREFIX + "provider to one of "
                        + List.of(OpenAiChatModel.OPENAI, OpenAiChatModel.OLLAMA, AnthropicChatModel.NAME)
                        + " or a ChatModelFactory name, or provide a CDI bean of type " + ChatModel.class.getName()));
        try {
            ChatModel created = create(provider, settings);
            LOG.info("Using language model provider '" + provider + "' (" + created.getClass().getName() + ")");
            return created;
        } catch (LLMException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new LLMException("Cannot create language model provider '" + provider + "': " + e.getMessage(), e);
        }
    }

    private ChatModel create(String provider, ModelSettings settings) {
        switch (provider) {
            case OpenAiChatModel.OPENAI:
                return OpenAiChatModel.openAi(settings);
            case OpenAiChatModel.OLLAMA:
                return OpenAiChatModel.ollama(settings);
            case AnthropicChatModel.NAME:
                return new AnthropicChatModel(settings);
            case TckChatModel.NAME:
                return new TckChatModel();
            default:
                for (ChatModelFactory factory : ServiceLoader.load(ChatModelFactory.class, applicationLoader)) {
                    if (factory.name().equalsIgnoreCase(provider)) {
                        return factory.create(settings);
                    }
                }
                throw new LLMException("Unknown language model provider '" + provider + "'");
        }
    }
}
