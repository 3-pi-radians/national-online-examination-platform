package org.noep.sa4.gateway.mock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Mock providers exist only when noep.mock.enabled=true (never in the prod profile). */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@ConditionalOnProperty(name = "noep.mock.enabled", havingValue = "true")
public @interface ConditionalOnMockProviders {}
