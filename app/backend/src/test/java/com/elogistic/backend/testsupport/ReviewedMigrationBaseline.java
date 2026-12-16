package com.elogistic.backend.testsupport;

import java.util.List;

/** Finite source-reviewed test expectation, never inferred from a running DB.
 * No I/O, Docker or lifecycle initialization: external foundation tests may use it.
 * Unknown future scripts still fail the exact source/portable inventory guard. */
public final class ReviewedMigrationBaseline {
    public static final List<String> VERSIONS = List.of(
        "1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
        "11", "12", "13", "14", "15", "16", "17", "18", "19", "20",
        "21", "22", "23", "24", "25", "26", "27", "28", "29", "30",
        "31", "32", "34", "35", "36", "37", "38", "39", "40", "41",
        "42", "43", "44", "45", "46", "47", "48", "49", "50", "52",
        "53", "55", "56", "57", "58", "59", "60", "61", "62", "63",
        "64", "65", "66", "67", "68", "69", "70", "71", "72", "73",
        "74", "74.1", "75", "76", "77", "78", "79", "80", "81", "82",
        "83", "84", "85", "86", "87", "88", "89", "90");
    public static final int COUNT = VERSIONS.size();
    public static List<String> pendingVersionsAfter(String version) {
        int index=VERSIONS.indexOf(version);
        if(index<0)throw new IllegalArgumentException("Unknown reviewed historical migration");
        return VERSIONS.subList(index+1,VERSIONS.size());
    }
    public static int pendingAfter(String version) { return pendingVersionsAfter(version).size(); }
    /**
     * Compare complete pre-V88 rows (SQL alias t) across the column addition.
     * Keep populated selections visible. Check SQL NULL independently after migration.
     * Query the composite via JSONB so this also parses before V88.
     */
    public static String legacyBookingRow(String table) {
        if (!"pricing.pilot_quote".equals(table)) return "to_jsonb(t)";
        return "(CASE WHEN to_jsonb(t)->'pickup_selection'='null'::jsonb "
                + "THEN to_jsonb(t)-'pickup_selection' ELSE to_jsonb(t) END)";
    }
    private ReviewedMigrationBaseline(){}
}
