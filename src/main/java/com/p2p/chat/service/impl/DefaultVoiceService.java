package com.p2p.chat.service.impl;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.media.WavAudioRecorder;
import com.p2p.chat.service.VoiceService;

import java.util.concurrent.CompletableFuture;

/**
 * Concrete {@link VoiceService} delegating microphone capture to {@link WavAudioRecorder}.
 */
public final class DefaultVoiceService implements VoiceService {

    private final AppConfig config;
    private final WavAudioRecorder recorder = new WavAudioRecorder();

    public DefaultVoiceService(AppConfig config) {
        this.config = config;
    }

    @Override
    public void startRecording() {
        try {
            recorder.start(config.getTempDir().resolve("voice"));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot start voice recording: " + e.getMessage(), e);
        }
    }

    @Override
    public CompletableFuture<RecordedVoice> stopRecording() {
        return CompletableFuture.supplyAsync(() -> {
            WavAudioRecorder.RecordingResult result = recorder.stop();
            if (result == null || result.filePath() == null) {
                throw new IllegalStateException("No active voice recording.");
            }
            return new RecordedVoice(result.filePath(), result.durationSeconds());
        });
    }

    @Override
    public void cancelRecording() {
        recorder.cancel();
    }

    @Override
    public boolean isRecording() {
        return recorder.isRecording();
    }
}
