package com.p2p.chat.service;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/**
 * Captures local microphone audio for P2P voice messages.
 */
public interface VoiceService {

    void startRecording();

    CompletableFuture<RecordedVoice> stopRecording();

    void cancelRecording();

    boolean isRecording();

    record RecordedVoice(Path audioFilePath, int durationSeconds) {}
}
