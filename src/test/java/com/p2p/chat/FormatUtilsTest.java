package com.p2p.chat;

import com.p2p.chat.ui.util.FormatUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FormatUtilsTest {

    @Test
    void formatsBytesAcrossUnits() {
        assertEquals("0 B", FormatUtils.formatBytes(0));
        assertEquals("512 B", FormatUtils.formatBytes(512));
        assertEquals("1.5 KB", FormatUtils.formatBytes(1536));
        assertEquals("2.00 MB", FormatUtils.formatBytes(2L * 1024 * 1024));
    }

    @Test
    void formatsSpeedAndEta() {
        assertEquals("0 B/s", FormatUtils.formatSpeed(0));
        assertEquals("500.0 KB/s", FormatUtils.formatSpeed(500 * 1024.0));
        assertEquals("3.50 MB/s", FormatUtils.formatSpeed(3.5 * 1024 * 1024));
        assertEquals("--", FormatUtils.formatEta(0));
        assertEquals("45s", FormatUtils.formatEta(45));
        assertEquals("2m 05s", FormatUtils.formatEta(125));
    }
}

