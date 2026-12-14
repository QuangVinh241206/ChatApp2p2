package com.p2p.chat.media;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Captures microphone audio into a WAV file for P2P voice messages.
 */
public final class WavAudioRecorder {

    private static final Logger log = LoggerFactory.getLogger(WavAudioRecorder.class);

    private final AudioFormat audioFormat = new AudioFormat(16000.0f, 16, 1, true, false);
    private final AtomicBoolean recording = new AtomicBoolean(false);
    private TargetDataLine targetLine;
    private Path currentOutputFile;
    private Instant startedAt;
    private Thread captureThread;

    public void start(Path tempDir) throws LineUnavailableException, IOException {
        if (!recording.compareAndSet(false, true)) {
            return;
        }
        Files.createDirectories(tempDir);
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, audioFormat);
        if (!AudioSystem.isLineSupported(info)) {
            recording.set(false);
            throw new LineUnavailableException("Microphone input line is not supported on this device.");
        }

        targetLine = (TargetDataLine) AudioSystem.getLine(info);
        targetLine.open(audioFormat);
        targetLine.start();

        currentOutputFile = tempDir.resolve("voice-" + UUID.randomUUID() + ".wav");
        startedAt = Instant.now();

        captureThread = Thread.ofVirtual().name("voice-capture").start(() -> {
            try (AudioInputStream audioStream = new AudioInputStream(targetLine)) {
                AudioSystem.write(audioStream, AudioFileFormat.Type.WAVE, currentOutputFile.toFile());
            } catch (IOException e) {
                log.warn("Voice capture stream ended with error: {}", e.getMessage());
            }
        });
    }

    public RecordingResult stop() {
        if (!recording.compareAndSet(true, false)) {
            return null;
        }
        if (targetLine != null) {
            targetLine.stop();
            targetLine.close();
        }
        if (captureThread != null) {
            try {
                captureThread.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        int durationSec = startedAt == null ? 0 : Math.max(1, (int) Duration.between(startedAt, Instant.now()).toSeconds());
        return new RecordingResult(currentOutputFile, durationSec);
    }

    public void cancel() {
        RecordingResult result = stop();
        if (result != null && result.filePath() != null) {
            try {
                Files.deleteIfExists(result.filePath());
            } catch (IOException ignored) {
            }
        }
    }

    public boolean isRecording() {
        return recording.get();
    }

    public record RecordingResult(Path filePath, int durationSeconds) {}
}
