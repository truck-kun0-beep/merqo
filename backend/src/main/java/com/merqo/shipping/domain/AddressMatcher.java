package com.merqo.shipping.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import com.merqo.shipping.domain.LocationCandidate.LocationKind;

/**
 * Matches the address of an order against the cached courier locations.
 *
 * <p>Responsibility: turn a district name and a free text address into a ranked list of cached
 * cities, zones and areas, and decide when the best one is clear enough to be chosen without asking
 * the staff.
 *
 * <p>The scoring is fully deterministic and documented:
 *
 * <ul>
 *   <li>The text is normalized: lower case, every run of punctuation or whitespace becomes a single
 *       space, and the ends are trimmed.
 *   <li>A candidate whose normalized name is exactly the searched text scores 1.0.
 *   <li>A candidate whose normalized name is contained in the searched text scores 0.9.
 *   <li>A candidate that shares every word of its name with the searched text scores 0.8.
 *   <li>A candidate that shares some of its words scores 0.5 multiplied by the share of the words
 *       it matched.
 *   <li>A candidate whose name and the searched text start with the same four characters scores
 *       0.6. This is what catches a misspelling such as {@code Dhanmondy} for {@code Dhanmondi}.
 *   <li>A candidate that shares nothing scores 0.0.
 * </ul>
 *
 * <p>Every kind of location is compared with the part of the address that names it, because the
 * three kinds come from three separate dropdowns and are never mixed:
 *
 * <ul>
 *   <li>A city is searched in the district of the order, because the district names the city.
 *   <li>A zone is searched in the district and in the address, because a zone is often written as
 *       the district and sometimes appears only in the free text.
 *   <li>An area is searched in the address, because an area is the most detailed part of it.
 * </ul>
 *
 * <p>The best candidate is only chosen automatically when it scores at least 0.85 and is at least
 * 0.2 ahead of the next one. Otherwise the staff picks from the list, because guessing a delivery
 * area wrong sends the parcel to the wrong place.
 *
 * <p>OOP concept: <b>Algorithm object with a documented strategy</b> — the scoring lives in one
 * class, so the same answer comes out every time and the rules can be unit tested.
 */
public final class AddressMatcher {

    /** The lowest score that still counts as a clear match. */
    public static final double AUTO_SELECT_MINIMUM_SCORE = 0.85;

    /** How far the best candidate must be ahead of the next one to be chosen automatically. */
    public static final double AUTO_SELECT_MINIMUM_MARGIN = 0.2;

    private AddressMatcher() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Scores one candidate against the searched text.
     *
     * @param candidateName the name of the cached location
     * @param searchedText the text to match
     * @return the score, from 0 to 1
     */
    public static double score(String candidateName, String searchedText) {
        String candidate = normalize(candidateName);
        String searched = normalize(searchedText);
        if (candidate.isEmpty() || searched.isEmpty()) {
            return 0.0;
        }
        if (candidate.equals(searched)) {
            return 1.0;
        }
        if (searched.contains(candidate) || candidate.contains(searched)) {
            return 0.9;
        }
        List<String> candidateWords = words(candidate);
        List<String> searchedWords = words(searched);
        if (candidateWords.isEmpty() || searchedWords.isEmpty()) {
            return 0.0;
        }
        int matched = 0;
        for (String candidateWord : candidateWords) {
            if (searchedWords.contains(candidateWord)) {
                matched++;
            }
        }
        if (matched == 0) {
            // No word in common, but a misspelling still starts the same way.
            return prefixScore(candidate, searched);
        }
        if (matched == candidateWords.size()) {
            return 0.8;
        }
        double wordScore = 0.5 * ((double) matched / candidateWords.size());
        return Math.max(wordScore, prefixScore(candidate, searched));
    }

    /**
     * The score of a name that starts the same way as the searched text.
     *
     * <p>The four characters are compared without the spaces, so {@code Dhanmondy} and {@code
     * Dhanmondi} still match. A name of less than five characters never matches this way, because
     * the first four letters of a short name say very little.
     *
     * @param candidate the normalized candidate name
     * @param searched the normalized searched text
     * @return the score, either 0.6 or 0.0
     */
    private static double prefixScore(String candidate, String searched) {
        String candidateLetters = candidate.replace(" ", "");
        String searchedLetters = searched.replace(" ", "");
        if (candidateLetters.length() < 5 || searchedLetters.length() < 5) {
            return 0.0;
        }
        if (candidateLetters.startsWith(searchedLetters.substring(0, 4))
                || searchedLetters.startsWith(candidateLetters.substring(0, 4))) {
            return 0.6;
        }
        return 0.0;
    }

    /**
     * Scores and ranks a list of cached locations against the address of an order.
     *
     * <p>Every candidate is scored against the part of the address that names its own kind, so a
     * city is never compared with an area. The result keeps the kinds in the order city, zone and
     * area, and inside a kind the best score comes first.
     *
     * @param district the district of the order, may be {@code null}
     * @param address the address of the order, may be {@code null}
     * @param candidates the cached locations to score
     * @return the candidates ordered by kind and then from the best score to the worst
     */
    public static List<LocationCandidate> rank(
            String district, String address, List<LocationCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        String districtText = normalize(district);
        String addressText = normalize(address);
        List<LocationCandidate> ranked = new ArrayList<>();
        for (LocationCandidate candidate : candidates) {
            ranked.add(
                    new LocationCandidate(
                            candidate.kind(),
                            candidate.externalId(),
                            candidate.name(),
                            candidate.parentExternalId(),
                            scoreForKind(candidate, districtText, addressText)));
        }
        ranked.sort(
                Comparator.comparingInt((LocationCandidate candidate) -> candidate.kind().ordinal())
                        .thenComparing(
                                Comparator.comparingDouble(LocationCandidate::score).reversed())
                        .thenComparing(LocationCandidate::name)
                        .thenComparing(LocationCandidate::externalId));
        return List.copyOf(ranked);
    }

    /**
     * Scores and ranks the cached locations of one kind against the address of an order.
     *
     * <p>The booking form shows one dropdown per kind, so the dropdown is always ranked on its own
     * kind.
     *
     * @param district the district of the order, may be {@code null}
     * @param address the address of the order, may be {@code null}
     * @param candidates the cached locations to score
     * @param kind the kind of location to keep
     * @return the candidates of that kind, from the best score to the worst
     */
    public static List<LocationCandidate> rankKind(
            String district,
            String address,
            List<LocationCandidate> candidates,
            LocationKind kind) {
        if (candidates == null || candidates.isEmpty() || kind == null) {
            return List.of();
        }
        String districtText = normalize(district);
        String addressText = normalize(address);
        List<LocationCandidate> ranked = new ArrayList<>();
        for (LocationCandidate candidate : candidates) {
            if (candidate.kind() != kind) {
                continue;
            }
            ranked.add(
                    new LocationCandidate(
                            candidate.kind(),
                            candidate.externalId(),
                            candidate.name(),
                            candidate.parentExternalId(),
                            scoreForKind(candidate, districtText, addressText)));
        }
        ranked.sort(
                Comparator.comparingDouble(LocationCandidate::score)
                        .reversed()
                        .thenComparing(LocationCandidate::name)
                        .thenComparing(LocationCandidate::externalId));
        return List.copyOf(ranked);
    }

    /**
     * The score of one candidate against the part of the address that names its kind.
     *
     * @param candidate the cached location
     * @param districtText the normalized district of the order
     * @param addressText the normalized address of the order
     * @return the score, from 0 to 1
     */
    public static double scoreForKind(
            LocationCandidate candidate, String districtText, String addressText) {
        if (candidate == null) {
            return 0.0;
        }
        double districtScore = score(candidate.name(), districtText);
        double addressScore = score(candidate.name(), addressText);
        return switch (candidate.kind()) {
            case CITY -> districtText.isEmpty() ? addressScore : districtScore;
            case ZONE -> Math.max(districtScore, addressScore);
            case AREA -> addressText.isEmpty() ? districtScore : addressScore;
        };
    }

    /**
     * Chooses the best candidate when it is clearly better than the next one.
     *
     * @param ranked the ranked candidates of one kind
     * @return the chosen candidate, or {@code null} when the staff must pick
     */
    public static LocationCandidate autoSelect(List<LocationCandidate> ranked) {
        if (ranked == null || ranked.isEmpty()) {
            return null;
        }
        LocationCandidate best = ranked.getFirst();
        if (!best.isClearMatch(AUTO_SELECT_MINIMUM_SCORE)) {
            return null;
        }
        if (ranked.size() == 1) {
            return best;
        }
        double margin = best.score() - ranked.get(1).score();
        return margin >= AUTO_SELECT_MINIMUM_MARGIN ? best : null;
    }

    /**
     * Normalizes a text so that the spelling of the courier does not matter.
     *
     * @param text the text to normalize
     * @return the normalized text
     */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder(text.length());
        boolean lastWasSpace = true;
        for (char character : text.toLowerCase(Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(character)) {
                builder.append(character);
                lastWasSpace = false;
            } else if (!lastWasSpace) {
                builder.append(' ');
                lastWasSpace = true;
            }
        }
        return builder.toString().trim();
    }

    private static List<String> words(String normalizedText) {
        List<String> result = new ArrayList<>();
        for (String word : normalizedText.split(" ")) {
            if (!word.isEmpty()) {
                result.add(word);
            }
        }
        return result;
    }
}
