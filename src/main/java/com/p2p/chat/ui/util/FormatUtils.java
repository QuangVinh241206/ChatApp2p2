package com.p2p.chat.ui.util;

/**
 * Human-readable formatting helpers for file sizes, transfer throughput, and ETA.
 */
public final class FormatUtils {

    private FormatUtils() {
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0) {
            return "0 B";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format("%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format("%.2f MB", mb);
        }
        double gb = mb / 1024.0;
        return String.format("%.2f GB", gb);
    }

    public static String formatSpeed(double bytesPerSec) {
        if (bytesPerSec <= 0) {
            return "0 B/s";
        }
        if (bytesPerSec < 1024) {
            return String.format("%.0f B/s", bytesPerSec);
        }
        double kb = bytesPerSec / 1024.0;
        if (kb < 1024) {
            return String.format("%.1f KB/s", kb);
        }
        double mb = kb / 1024.0;
        return String.format("%.2f MB/s", mb);
    }

    public static String formatEta(long etaSeconds) {
        if (etaSeconds <= 0) {
            return "--";
        }
        if (etaSeconds < 60) {
            return etaSeconds + "s";
        }
        long minutes = etaSeconds / 60;
        long seconds = etaSeconds % 60;
        if (minutes < 60) {
            return String.format("%dm %02ds", minutes, seconds);
        }
        long hours = minutes / 60;
        minutes %= 60;
        return String.format("%dh %02dm", hours, minutes);
    }
}

