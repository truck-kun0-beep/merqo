package com.merqo.shipping.domain;

/**
 * The answer of a read only check of the courier credentials.
 *
 * <p>Responsibility: tell whether the credentials of a courier work, without ever showing a secret.
 *
 * <p>OOP concept: <b>Immutable value object</b>.
 *
 * @param courier the courier that was checked
 * @param configured whether the courier has credentials at all
 * @param reachable whether the courier answered the read only check
 * @param message a short explanation without any secret, may be {@code null}
 */
public record CredentialCheck(
        Courier courier, boolean configured, boolean reachable, String message) {

    /**
     * Whether the credentials may be used for a booking.
     *
     * @return {@code true} when the courier is configured and answered
     */
    public boolean isUsable() {
        return configured && reachable;
    }
}
