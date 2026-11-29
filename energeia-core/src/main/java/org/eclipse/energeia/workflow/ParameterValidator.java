/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.eclipse.energeia.workflow;

import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.BeanManager;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;

import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Validates phase method parameters with Jakarta Validation before the method is invoked. Only
 * methods that declare a constraint or {@code @Valid} are validated; without a Jakarta Validation
 * implementation nothing is.
 */
final class ParameterValidator {

    private static final Logger LOG = Logger.getLogger(ParameterValidator.class.getName());

    private final BeanManager beanManager;
    private volatile Object validator;
    private volatile boolean unavailable;

    ParameterValidator(BeanManager beanManager) {
        this.beanManager = beanManager;
    }

    /**
     * @throws jakarta.validation.ConstraintViolationException if a parameter violates a constraint
     */
    void validate(Object target, PhaseMethod phase, Object[] arguments) {
        if (!phase.validated() || unavailable) {
            return;
        }
        Object current = validator;
        if (current == null) {
            current = lookup();
            if (current == null) {
                return;
            }
        }
        Bridge.validate(current, target, phase, arguments);
    }

    private synchronized Object lookup() {
        if (validator != null || unavailable) {
            return validator;
        }
        try {
            validator = Bridge.lookup(beanManager);
        } catch (LinkageError | RuntimeException e) {
            LOG.log(Level.WARNING, "Jakarta Validation is unavailable; phase method parameters are not validated", e);
            unavailable = true;
        }
        return validator;
    }

    /** Holds every reference to Jakarta Validation, so this class loads without it. */
    private static final class Bridge {

        static Object lookup(BeanManager beanManager) {
            Bean<?> bean = beanManager.resolve(beanManager.getBeans(Validator.class));
            if (bean != null) {
                return beanManager.getReference(bean, Validator.class, beanManager.createCreationalContext(bean));
            }
            return jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator();
        }

        static void validate(Object validator, Object target, PhaseMethod phase, Object[] arguments) {
            Set<ConstraintViolation<Object>> violations =
                    ((Validator) validator).forExecutables().validateParameters(target, phase.method(), arguments);
            if (!violations.isEmpty()) {
                throw new ConstraintViolationException(violations);
            }
        }
    }
}
