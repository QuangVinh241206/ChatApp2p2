package com.p2p.chat.service.impl;

import com.p2p.chat.config.AppConfig;
import com.p2p.chat.media.WavAudioRecorder;
import com.p2p.chat.service.VoiceService;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Concrete {@link VoiceService} delegating microphone capture to {@link WavAudioRecorder}
 * with configured sample rate, duration cap, and size cap.
 */
public final class DefaultVoiceService implements VoiceService {

    private static final Executor VIRTUAL = task -> Thread.ofVirtual().name("p2p-voice-api").start(task);

    private final AppConfig config;
    private final WavAudioRecorder recorder;

    public DefaultVoiceService(AppConfig config) {
        this.config = config;
        float sampleRate = config.getInt("media.voice.sample.rate", null, 16000);
        int sampleBits = config.getInt("media.voice.sample.bits", null, 16);
        int channels = config.getInt("media.voice.channels", null, 1);
        int maxDurationSec = config.getInt("media.voice.max.duration.seconds", null,
                WavAudioRecorder.DEFAULT_MAX_DURATION_SECONDS);
        long maxBytes = config.getInt("media.voice.max.size.mb", null, 10) * 1024L * 1024L;

        this.recorder = new WavAudioRecorder(sampleRate, sampleBits, channels, maxDurationSec, maxBytes);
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
        }, VIRTUAL);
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
