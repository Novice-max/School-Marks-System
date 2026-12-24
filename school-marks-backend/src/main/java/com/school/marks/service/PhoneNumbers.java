package com.school.marks.service;

/**
 * Kenyan phone numbers in one shape, so the same parent typed as
 * "0712 345 678", "+254712345678" or "712345678" is recognised as one person.
 */
public final class PhoneNumbers {
    private PhoneNumbers() {}

    /** Returns 2547XXXXXXXX / 2541XXXXXXXX, or throws with a message the office can act on. */
    public static String normalise(String raw) {
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("Phone number is required");
        String d = raw.replaceAll("[\\s\\-().]", "");
        if (d.startsWith("+")) d = d.substring(1);
        if (!d.matches("\\d+")) throw new IllegalArgumentException("Phone number can only contain digits: " + raw);
        if (d.length() == 10 && d.startsWith("0")) d = "254" + d.substring(1);       // 0712345678
        else if (d.length() == 9 && (d.startsWith("7") || d.startsWith("1"))) d = "254" + d; // 712345678
        if (d.length() == 12 && d.startsWith("254") && (d.charAt(3) == '7' || d.charAt(3) == '1')) return d;
        if (d.length() >= 10 && d.length() <= 15 && !d.startsWith("254")) return d;  // foreign number, kept as typed
        throw new IllegalArgumentException("Not a valid phone number: " + raw + " (use e.g. 0712 345 678)");
    }

    /** Optional number: blank → null. */
    public static String normaliseOptional(String raw) {
        return raw == null || raw.isBlank() ? null : normalise(raw);
    }

    /** 254712345678 → 0712 345 678 for display. */
    public static String display(String stored) {
        if (stored == null) return null;
        if (stored.length() == 12 && stored.startsWith("254"))
            return "0" + stored.substring(3, 6) + " " + stored.substring(6, 9) + " " + stored.substring(9);
        return "+" + stored;
    }
}
