package com.merqo.tenancy;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Opts a test class or method out of automatic {@link
 * TenantProvisioningService#DEFAULT_BUSINESS_ID} binding so multi-tenant or fail-closed tests
 * observe a clean {@code null} {@link TenantContext}.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface WithoutDefaultTenant {}
