package com.merqo.tenancy;

import java.io.IOException;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;

import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.web.servlet.setup.ConfigurableMockMvcBuilder;

/**
 * Keeps MockMvc requests faithful to production (starting every HTTP dispatch with {@link
 * TenantContext} cleared and verifying {@code TenantRequestCleanupFilter} leaves it cleared), then
 * restores {@link TenantProvisioningService#DEFAULT_BUSINESS_ID} only for legacy single-tenant test
 * methods whose post-request repository assertions or {@code @AfterEach} hooks run on the same
 * JUnit thread.
 */
@Configuration
public class TestMockMvcTenantConfiguration {

    @Bean
    public MockMvcBuilderCustomizer defaultTenantMockMvcRestorationCustomizer() {
        return new MockMvcBuilderCustomizer() {
            @Override
            public void customize(ConfigurableMockMvcBuilder<?> builder) {
                builder.addFilters(
                        new Filter() {
                            @Override
                            public void doFilter(
                                    ServletRequest request,
                                    ServletResponse response,
                                    FilterChain chain)
                                    throws IOException, ServletException {
                                TenantContext.clear();
                                try {
                                    chain.doFilter(request, response);
                                } finally {
                                    if (DefaultTenantTestExecutionListener
                                            .isDefaultTenantEnabled()) {
                                        TenantContext.set(
                                                TenantProvisioningService.DEFAULT_BUSINESS_ID);
                                    } else {
                                        TenantContext.clear();
                                    }
                                }
                            }
                        });
            }
        };
    }
}
