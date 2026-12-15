package com.merqo.tenancy;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.support.AbstractTestExecutionListener;

/**
 * Binds {@link TenantProvisioningService#DEFAULT_BUSINESS_ID} on the test thread for single-tenant
 * test suites unless {@link WithoutDefaultTenant} is present, clearing it strictly after each test.
 */
public class DefaultTenantTestExecutionListener extends AbstractTestExecutionListener {

    private static final ThreadLocal<Boolean> DEFAULT_TENANT_ENABLED = new ThreadLocal<>();

    @Override
    public int getOrder() {
        return 2500;
    }

    public static boolean isDefaultTenantEnabled() {
        return Boolean.TRUE.equals(DEFAULT_TENANT_ENABLED.get());
    }

    @Override
    public void beforeTestMethod(TestContext testContext) {
        boolean optOut =
                AnnotatedElementUtils.hasAnnotation(
                                testContext.getTestMethod(), WithoutDefaultTenant.class)
                        || AnnotatedElementUtils.hasAnnotation(
                                testContext.getTestClass(), WithoutDefaultTenant.class);
        if (optOut) {
            DEFAULT_TENANT_ENABLED.set(Boolean.FALSE);
            TenantContext.clear();
        } else {
            DEFAULT_TENANT_ENABLED.set(Boolean.TRUE);
            TenantContext.set(TenantProvisioningService.DEFAULT_BUSINESS_ID);
        }
    }

    @Override
    public void afterTestMethod(TestContext testContext) {
        DEFAULT_TENANT_ENABLED.remove();
        TenantContext.clear();
    }
}
