package com.merqo.shipping.domain;

/**
 * One cached courier location, scored against the address of an order.
 *
 * <p>Responsibility: hold the identity of a cached city, zone or area together with the score the
 * {@link AddressMatcher} gave it, so the booking form can show the ranked list and the automatic
 * choice at the same time.
 *
 * <p>OOP concept: <b>Immutable value object</b> — the candidate never changes after the matcher has
 * scored it.
 *
 * @param kind the kind of the location
 * @param externalId the identifier the courier knows this location by
 * @param name the name of the location as the courier writes it
 * @param parentExternalId the identifier of the parent location, {@code null} for a city
 * @param score how well the location matches the address, from 0 to 1
 */
public record LocationCandidate(
        LocationKind kind, String externalId, String name, String parentExternalId, double score) {

    /** The kinds of location a courier directory holds. */
    public enum LocationKind {
        /** A city. */
        CITY,
        /** A zone inside a city. */
        ZONE,
        /** An area inside a zone. */
        AREA
    }

    /**
     * Whether this candidate is good enough to be chosen without asking the staff.
     *
     * @param minimumScore the lowest score that still counts as a clear match
     * @return {@code true} when the score reaches the minimum
     */
    public boolean isClearMatch(double minimumScore) {
        return score >= minimumScore;
    }
}
