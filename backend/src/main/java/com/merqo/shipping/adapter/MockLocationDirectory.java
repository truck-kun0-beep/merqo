package com.merqo.shipping.adapter;

import java.util.List;

import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.LocationCandidate.LocationKind;
import com.merqo.shipping.domain.LocationOption;

/**
 * The location directory of the simulated courier.
 *
 * <p>Responsibility: hold the cities, zones and areas that the mock courier knows, so the Pathao
 * style booking can be demonstrated without a courier account.
 *
 * <p>The names are the ordinary districts and areas of Dhaka. They are the seed of the cache, not a
 * copy of the Pathao directory: the real directory is fetched from the courier in slice K.
 *
 * <p>OOP concept: <b>Static factory of an immutable value</b> — the directory never changes, so it
 * is built once.
 */
public final class MockLocationDirectory {

    /** The cities the simulated courier knows. */
    public static final List<LocationOption> CITIES =
            List.of(
                    new LocationOption(LocationKind.CITY, "1", "Dhaka", null),
                    new LocationOption(LocationKind.CITY, "2", "Chattogram", null),
                    new LocationOption(LocationKind.CITY, "3", "Sylhet", null),
                    new LocationOption(LocationKind.CITY, "4", "Rajshahi", null),
                    new LocationOption(LocationKind.CITY, "5", "Khulna", null),
                    new LocationOption(LocationKind.CITY, "6", "Barishal", null),
                    new LocationOption(LocationKind.CITY, "7", "Rangpur", null),
                    new LocationOption(LocationKind.CITY, "8", "Mymensingh", null),
                    new LocationOption(LocationKind.CITY, "9", "Cumilla", null),
                    new LocationOption(LocationKind.CITY, "10", "Narayanganj", null));

    /** The zones of Dhaka, the city the mock warehouse ships from. */
    public static final List<LocationOption> DHAKA_ZONES =
            List.of(
                    new LocationOption(LocationKind.ZONE, "298", "Dhanmondi", "1"),
                    new LocationOption(LocationKind.ZONE, "1070", "Abdullahpur Uttara", "1"),
                    new LocationOption(LocationKind.ZONE, "1071", "Mirpur", "1"),
                    new LocationOption(LocationKind.ZONE, "1072", "Mohammadpur", "1"),
                    new LocationOption(LocationKind.ZONE, "1073", "Mohakhali", "1"),
                    new LocationOption(LocationKind.ZONE, "1074", "Tejgaon", "1"),
                    new LocationOption(LocationKind.ZONE, "1075", "Gulshan", "1"),
                    new LocationOption(LocationKind.ZONE, "1076", "Banani", "1"),
                    new LocationOption(LocationKind.ZONE, "1077", "Baridhara", "1"),
                    new LocationOption(LocationKind.ZONE, "1078", "Bashundhara", "1"),
                    new LocationOption(LocationKind.ZONE, "1079", "Pallabi", "1"),
                    new LocationOption(LocationKind.ZONE, "1080", "Kafrul", "1"));

    /** The zones of the other cities of the directory. */
    public static final List<LocationOption> OTHER_ZONES =
            List.of(
                    new LocationOption(LocationKind.ZONE, "201", "Chattogram City", "2"),
                    new LocationOption(LocationKind.ZONE, "202", "Agrabad", "2"),
                    new LocationOption(LocationKind.ZONE, "301", "Sylhet City", "3"),
                    new LocationOption(LocationKind.ZONE, "302", "Zindabazar", "3"),
                    new LocationOption(LocationKind.ZONE, "401", "Rajshahi City", "4"),
                    new LocationOption(LocationKind.ZONE, "501", "Khulna City", "5"),
                    new LocationOption(LocationKind.ZONE, "601", "Barishal City", "6"),
                    new LocationOption(LocationKind.ZONE, "701", "Rangpur City", "7"),
                    new LocationOption(LocationKind.ZONE, "801", "Mymensingh City", "8"),
                    new LocationOption(LocationKind.ZONE, "901", "Cumilla City", "9"),
                    new LocationOption(LocationKind.ZONE, "1001", "Narayanganj City", "10"));

    /** The areas of Dhanmondi. */
    public static final List<LocationOption> DHANMONDI_AREAS =
            List.of(
                    new LocationOption(LocationKind.AREA, "37", "Road 1", "298"),
                    new LocationOption(LocationKind.AREA, "38", "Road 4", "298"),
                    new LocationOption(LocationKind.AREA, "39", "Road 7", "298"),
                    new LocationOption(LocationKind.AREA, "40", "Road 11", "298"),
                    new LocationOption(LocationKind.AREA, "41", "Zigatola", "298"),
                    new LocationOption(LocationKind.AREA, "42", "Shantinagar", "298"));

    /** The areas of every other zone of the directory. */
    public static final List<LocationOption> OTHER_AREAS =
            List.of(
                    new LocationOption(LocationKind.AREA, "2001", "Sector 1", "1070"),
                    new LocationOption(LocationKind.AREA, "2002", "Sector 4", "1070"),
                    new LocationOption(LocationKind.AREA, "2003", "Kazipara", "1071"),
                    new LocationOption(LocationKind.AREA, "2004", "Mirpur 10", "1071"),
                    new LocationOption(LocationKind.AREA, "2005", "Shahjahanpur", "1072"),
                    new LocationOption(LocationKind.AREA, "2006", "Farmgate", "1073"),
                    new LocationOption(
                            LocationKind.AREA, "2007", "Tejgaon Industrial Area", "1074"),
                    new LocationOption(LocationKind.AREA, "2008", "Gulshan 1", "1075"),
                    new LocationOption(LocationKind.AREA, "2009", "Banani 11", "1076"),
                    new LocationOption(LocationKind.AREA, "2010", "Baridhara DOHS", "1077"),
                    new LocationOption(
                            LocationKind.AREA, "2011", "Bashundhara Residential", "1078"),
                    new LocationOption(LocationKind.AREA, "2012", "Pallabi Model Town", "1079"),
                    new LocationOption(LocationKind.AREA, "2013", "Kafrul", "1080"));

    private MockLocationDirectory() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Every location of the simulated directory.
     *
     * @return the cities, the zones and the areas
     */
    public static List<LocationOption> all() {
        java.util.List<LocationOption> all = new java.util.ArrayList<>();
        all.addAll(CITIES);
        all.addAll(DHAKA_ZONES);
        all.addAll(OTHER_ZONES);
        all.addAll(DHANMONDI_AREAS);
        all.addAll(OTHER_AREAS);
        return List.copyOf(all);
    }

    /**
     * The courier the seeded directory belongs to.
     *
     * @return Pathao, because Pathao is the courier that needs the location identifiers
     */
    public static Courier courier() {
        return Courier.PATHAO;
    }
}
