package com.merqo.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TenantContextTest {

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void setGetRequireClearAndNestedRestoration() {
        assertNull(TenantContext.get());
        assertTrue(TenantContext.current().isEmpty());
        assertThrows(IllegalStateException.class, TenantContext::require);

        UUID bizA = UUID.randomUUID();
        UUID bizB = UUID.randomUUID();

        TenantContext.runWith(
                bizA,
                () -> {
                    assertEquals(bizA, TenantContext.require());
                    String inner =
                            TenantContext.callWith(
                                    bizB,
                                    () -> {
                                        assertEquals(bizB, TenantContext.require());
                                        return "ok";
                                    });
                    assertEquals("ok", inner);
                    assertEquals(bizA, TenantContext.require());
                });

        assertNull(TenantContext.get());
    }

    @Test
    void restoresPreviousTenantWhenActionThrows() {
        UUID bizA = UUID.randomUUID();
        UUID bizB = UUID.randomUUID();

        TenantContext.set(bizA);
        assertThrows(
                RuntimeException.class,
                () ->
                        TenantContext.runWith(
                                bizB,
                                () -> {
                                    assertEquals(bizB, TenantContext.get());
                                    throw new RuntimeException("boom");
                                }));
        assertEquals(bizA, TenantContext.get());
    }
}
