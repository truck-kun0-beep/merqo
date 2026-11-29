package com.merqo.shipping.domain;

/**
 * One entry of the courier location directory.
 *
 * <p>Responsibility: hold the identifier and the name of a city, zone or area of a courier.
 *
 * <p>OOP concept: <b>Immutable value object</b>.
 *
 * @param kind the kind of the location
 * @param externalId the identifier the courier knows this location by
 * @param name the name of the location as the courier writes it
 * @param parentExternalId the identifier of the parent location, {@code null} for a city
 */
public record LocationOption(
        LocationCandidate.LocationKind kind,
        String externalId,
        String name,
        String parentExternalId) {

    /**
     * Turns the option into a candidate the {@link AddressMatcher} can score.
     *
     * @return the candidate without a score
     */
    public LocationCandidate toCandidate() {
        return new LocationCandidate(kind, externalId, name, parentExternalId, 0.0);
    }
}
