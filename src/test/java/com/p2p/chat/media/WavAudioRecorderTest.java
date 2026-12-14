package com.p2p.chat.media;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WavAudioRecorderTest {

    @Test
    void rejectsInvalidLimits() {
        assertThrows(IllegalArgumentException.class,
                () -> new WavAudioRecorder(16000f, 16, 1, 0, 1024 * 1024));
        assertThrows(IllegalArgumentException.class,
                () -> new WavAudioRecorder(16000f, 16, 1, 60, 44));
    }

    @Test
    void idleStopAndCancelAreSafe() {
        WavAudioRecorder recorder = new WavAudioRecorder(16000f, 16, 1, 30, 1024 * 1024);
        assertFalse(recorder.isRecording());
        assertEquals(0, recorder.getElapsedSeconds());
        assertEquals(30, recorder.getMaxDurationSeconds());
        assertEquals(1024 * 1024L, recorder.getMaxBytes());
        assertNull(recorder.stop());
        recorder.cancel();
        assertFalse(recorder.isRecording());
    }
}
