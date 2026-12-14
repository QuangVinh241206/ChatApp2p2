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
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Captures microphone audio into a WAV file for P2P voice messages.
 * <p>
 * Hardened for Phase 3:
 * <ul>
 *   <li>Gracefully falls back across common PCM formats if the preferred format is unsupported by the mic driver.</li>
 *   <li>Enforces both maximum duration ({@code maxDurationSeconds}) and maximum byte size ({@code maxBytes}) so
 *       recordings never grow unbounded or exceed P2P frame limits.</li>
 *   <li>Cleans up partial/corrupt files if capture fails or is cancelled.</li>
 * </ul>
 */
public final class WavAudioRecorder {

    private static final Logger log = LoggerFactory.getLogger(WavAudioRecorder.class);

    public static final int DEFAULT_MAX_DURATION_SECONDS = 120;
    public static final long DEFAULT_MAX_BYTES = 10L * 1024 * 1024;
    private static final int WAV_HEADER_MIN_BYTES = 44;

    private final AudioFormat preferredFormat;
    private final int maxDurationSeconds;
    private final long maxBytes;

    private final AtomicBoolean recording = new AtomicBoolean(false);
    private final AtomicBoolean limitReached = new AtomicBoolean(false);

    private volatile TargetDataLine targetLine;
    private volatile AudioFormat activeFormat;
    private volatile Path currentOutputFile;
    private volatile Instant startedAt;
    private volatile Thread captureThread;
    private volatile String lastCaptureError;

    public WavAudioRecorder() {
        this(16000.0f, 16, 1, DEFAULT_MAX_DURATION_SECONDS, DEFAULT_MAX_BYTES);
    }

    public WavAudioRecorder(
            float sampleRate,
            int sampleBits,
            int channels,
            int maxDurationSeconds,
            long maxBytes
    ) {
        if (maxDurationSeconds <= 0) {
            throw new IllegalArgumentException("maxDurationSeconds must be positive");
        }
        if (maxBytes <= WAV_HEADER_MIN_BYTES) {
            throw new IllegalArgumentException("maxBytes must be greater than WAV header size");
        }
        this.preferredFormat = new AudioFormat(sampleRate, sampleBits, channels, true, false);
        this.maxDurationSeconds = maxDurationSeconds;
        this.maxBytes = maxBytes;
    }

    /**
     * Checks whether any supported microphone capture line is currently available on this host.
     */
    public boolean isMicrophoneAvailable() {
        return resolveSupportedFormat() != null;
    }

    public synchronized void start(Path tempDir) throws LineUnavailableException, IOException {
        if (!recording.compareAndSet(false, true)) {
            return;
        }
        limitReached.set(false);
        lastCaptureError = null;

        AudioFormat format = resolveSupportedFormat();
        if (format == null) {
            recording.set(false);
            throw new LineUnavailableException(
                    "No compatible microphone input device found. Check OS audio permissions and mic connection.");
        }

        Files.createDirectories(tempDir);
        DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);
        TargetDataLine line;
        try {
            line = (TargetDataLine) AudioSystem.getLine(info);
            line.open(format);
            line.start();
        } catch (LineUnavailableException | SecurityException | IllegalArgumentException e) {
            recording.set(false);
            throw new LineUnavailableException("Microphone is busy or unavailable: " + e.getMessage());
        }

        this.activeFormat = format;
        this.targetLine = line;
        this.currentOutputFile = tempDir.resolve("voice-" + UUID.randomUUID() + ".wav");
        this.startedAt = Instant.now();

        long maxPcmBytes = Math.max(1024L, maxBytes - WAV_HEADER_MIN_BYTES);
        long maxDurationMs = maxDurationSeconds * 1000L;

        captureThread = Thread.ofVirtual().name("voice-capture").start(() ->
                captureBoundedPcmToWav(line, format, currentOutputFile, maxPcmBytes, maxDurationMs));
    }

    private void captureBoundedPcmToWav(
            TargetDataLine line,
            AudioFormat format,
            Path outputFile,
            long maxPcmBytes,
            long maxDurationMs
    ) {
        ByteArrayOutputStream pcmBuffer = new ByteArrayOutputStream(32 * 1024);
        byte[] chunk = new byte[4096];
        long startMs = System.currentTimeMillis();

        try {
            while (recording.get()) {
                if (System.currentTimeMillis() - startMs >= maxDurationMs || pcmBuffer.size() >= maxPcmBytes) {
                    limitReached.set(true);
                    recording.set(false);
                    line.stop();
                    line.close();
                    log.info("Voice recording auto-stopped upon reaching limit ({}s / {} bytes)",
                            maxDurationSeconds, maxBytes);
                    break;
                }
                int remaining = (int) Math.min(chunk.length, maxPcmBytes - pcmBuffer.size());
                if (remaining <= 0) {
                    break;
                }
                int read = line.read(chunk, 0, remaining);
                if (read > 0) {
                    pcmBuffer.write(chunk, 0, read);
                } else if (read < 0) {
                    break;
                }
            }

            byte[] pcmBytes = pcmBuffer.toByteArray();
            if (pcmBytes.length == 0) {
                return;
            }
            long frameLength = pcmBytes.length / Math.max(1, format.getFrameSize());
            try (AudioInputStream ais = new AudioInputStream(
                    new ByteArrayInputStream(pcmBytes), format, frameLength)) {
                AudioSystem.write(ais, AudioFileFormat.Type.WAVE, outputFile.toFile());
            }
        } catch (IOException e) {
            lastCaptureError = e.getMessage();
            log.warn("Voice capture failed: {}", e.getMessage());
            deleteQuietly(outputFile);
        } finally {
            if (line.isOpen()) {
                line.stop();
                line.close();
            }
        }
    }

    public synchronized RecordingResult stop() {
        boolean wasRecording = recording.compareAndSet(true, false);
        boolean autoStopped = !wasRecording && limitReached.getAndSet(false);
        if (!wasRecording && !autoStopped) {
            return null;
        }

        TargetDataLine line = targetLine;
        if (line != null && line.isOpen()) {
            line.stop();
            line.close();
        }
        Thread thread = captureThread;
        if (thread != null) {
            try {
                thread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        Path file = currentOutputFile;
        if (lastCaptureError != null) {
            throw new IllegalStateException("Voice capture error: " + lastCaptureError);
        }
        if (file == null || !Files.exists(file)) {
            throw new IllegalStateException("No audio data was captured from the microphone.");
        }
        try {
            long fileSize = Files.size(file);
            if (fileSize <= WAV_HEADER_MIN_BYTES) {
                deleteQuietly(file);
                throw new IllegalStateException("Recorded voice clip is empty.");
            }
        } catch (IOException e) {
            deleteQuietly(file);
            throw new IllegalStateException("Could not verify recorded voice file: " + e.getMessage(), e);
        }

        int durationSec = startedAt == null
                ? 1
                : Math.min(maxDurationSeconds, Math.max(1, (int) Duration.between(startedAt, Instant.now()).toSeconds()));
        return new RecordingResult(file, durationSec);
    }

    public synchronized void cancel() {
        recording.set(false);
        limitReached.set(false);
        TargetDataLine line = targetLine;
        if (line != null && line.isOpen()) {
            line.stop();
            line.close();
        }
        Thread thread = captureThread;
        if (thread != null) {
            try {
                thread.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        deleteQuietly(currentOutputFile);
        currentOutputFile = null;
    }

    public boolean isRecording() {
        return recording.get();
    }

    public int getElapsedSeconds() {
        if (!recording.get() || startedAt == null) {
            return 0;
        }
        return (int) Math.max(0, Duration.between(startedAt, Instant.now()).toSeconds());
    }

    public int getMaxDurationSeconds() {
        return maxDurationSeconds;
    }

    public long getMaxBytes() {
        return maxBytes;
    }

    private AudioFormat resolveSupportedFormat() {
        List<AudioFormat> candidates = List.of(
                preferredFormat,
                new AudioFormat(44100.0f, 16, 1, true, false),
                new AudioFormat(16000.0f, 16, 1, true, true),
                new AudioFormat(8000.0f, 16, 1, true, false)
        );
        for (AudioFormat candidate : candidates) {
            if (AudioSystem.isLineSupported(new DataLine.Info(TargetDataLine.class, candidate))) {
                return candidate;
            }
        }
        return null;
    }

    private static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
            }
        }
    }

    public record RecordingResult(Path filePath, int durationSeconds) {
    }
}
