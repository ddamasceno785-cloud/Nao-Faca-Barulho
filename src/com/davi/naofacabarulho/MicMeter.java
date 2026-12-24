package com.davi.naofacabarulho;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.util.ArrayList;
import java.util.List;

/**
 * Mede SOMENTE o volume do microfone, localmente.
 * Nenhum áudio é gravado em arquivo nem enviado: as amostras são
 * reduzidas a um número (dB) e descartadas na hora.
 */
public final class MicMeter {
    private volatile boolean running;
    private Thread thread;
    private AudioRecord recorder;

    /** Nível atual suavizado em dBFS. */
    public volatile double levelDb = -90.0;
    /** Pico recente (decai devagar), para pegar gritos curtos. */
    public volatile double peakDb = -90.0;
    /** Linha de base do ambiente após calibração. */
    public volatile double baselineDb = -55.0;
    public volatile boolean calibrated;
    public volatile boolean failed;

    private final List<Double> calibrationSamples = new ArrayList<>();
    private volatile boolean collecting;

    public synchronized void start() {
        if (running) return;
        failed = false;
        running = true;
        thread = new Thread(this::loop, "mic-meter");
        thread.setDaemon(true);
        thread.start();
    }

    public synchronized void stop() {
        running = false;
        if (thread != null) {
            try { thread.join(400); } catch (InterruptedException ignored) {}
            thread = null;
        }
        releaseRecorder();
    }

    public void beginCalibration() {
        synchronized (calibrationSamples) { calibrationSamples.clear(); }
        collecting = true;
        calibrated = false;
    }

    public void finishCalibration() {
        collecting = false;
        synchronized (calibrationSamples) {
            baselineDb = Logic.baselineFromSamples(calibrationSamples);
        }
        calibrated = true;
    }

    /** Barulho acima do ambiente, em dB. */
    public double relativeDb() {
        return Math.max(levelDb, peakDb) - baselineDb;
    }

    private void releaseRecorder() {
        if (recorder != null) {
            try { recorder.stop(); } catch (Exception ignored) {}
            recorder.release();
            recorder = null;
        }
    }

    private void loop() {
        final int sampleRate = 16000;
        int minBuf = AudioRecord.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuf <= 0) { failed = true; running = false; return; }
        int bufSize = Math.max(minBuf, sampleRate / 5); // ~200ms
        AudioRecord rec;
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                rec.release();
                rec = new AudioRecord(MediaRecorder.AudioSource.MIC,
                        sampleRate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, bufSize);
            }
        } catch (Exception e) {
            failed = true; running = false; return;
        }
        recorder = rec;
        short[] buffer = new short[sampleRate / 20]; // 50ms por leitura
        try {
            rec.startRecording();
            double smoothed = -90.0;
            while (running) {
                int read = rec.read(buffer, 0, buffer.length);
                if (read <= 0) {
                    try { Thread.sleep(20); } catch (InterruptedException ignored) {}
                    continue;
                }
                double sum = 0;
                for (int i = 0; i < read; i++) {
                    double v = buffer[i] / 32768.0;
                    sum += v * v;
                }
                double rms = Math.sqrt(sum / read);
                double db = Logic.rmsToDb(rms);
                // Sobe rápido, desce devagar: pega o susto sem tremer.
                if (db > smoothed) smoothed = smoothed + (db - smoothed) * 0.75;
                else smoothed = smoothed + (db - smoothed) * 0.25;
                levelDb = smoothed;
                if (db > peakDb) peakDb = db;
                else peakDb = Math.max(smoothed, peakDb - 1.2); // ~24 dB/s de queda
                if (collecting) {
                    synchronized (calibrationSamples) {
                        if (calibrationSamples.size() < 200) calibrationSamples.add(db);
                    }
                }
            }
        } catch (Exception e) {
            failed = true;
        } finally {
            releaseRecorder();
        }
    }
}
