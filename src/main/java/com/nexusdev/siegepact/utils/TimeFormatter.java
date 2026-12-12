package com.nexusdev.siegepact.utils;

/**
 * Formats millisecond durations into compact human-readable strings (e.g., "23h 14m 08s").
 */
public final class TimeFormatter {

    private TimeFormatter() {
    }

    public static String formatDuration(long millis) {
        if (millis <= 0L) {
            return "0s";
        }

        long totalSeconds = (millis + 999L) / 1000L; // Ceil so "0s" is never shown while active
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;

        StringBuilder sb = new StringBuilder();
        if (hours > 0L) {
            sb.append(hours).append("h ");
        }
        if (minutes > 0L || hours > 0L) {
            sb.append(minutes).append("m ");
        }
        sb.append(seconds).append("s");
        return sb.toString().trim();
    }
}