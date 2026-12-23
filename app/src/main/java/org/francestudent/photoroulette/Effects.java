package org.francestudent.photoroulette;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.Random;

/** Sounds, computed by the app, and vibrations. Everything follows the silent mode of the phone. */
final class Effects {
    private static final int RATE = 22050;

    private final AudioManager audio;
    private final Vibrator vibrator;
    private ToneGenerator tones;
    private AudioTrack drum;
    private AudioTrack music;

    Effects(Context context) {
        audio = context.getSystemService(AudioManager.class);
        vibrator = context.getSystemService(Vibrator.class);
        try {
            tones = new ToneGenerator(AudioManager.STREAM_SYSTEM, 70);
        } catch (RuntimeException unavailable) {
            tones = null;
        }
    }

    void round() {
        play(ToneGenerator.TONE_PROP_PROMPT, 180);
        vibrate(0, 40);
    }

    void win() {
        play(ToneGenerator.TONE_PROP_ACK, 250);
        vibrate(0, 50, 70, 50, 70, 120);
    }

    void lose() {
        play(ToneGenerator.TONE_PROP_NACK, 300);
        vibrate(0, 250);
    }

    void tick() {
        play(ToneGenerator.TONE_PROP_BEEP, 60);
    }

    void nudge() {
        play(ToneGenerator.TONE_PROP_BEEP2, 250);
        vibrate(0, 120, 80, 120, 80, 250);
    }

    /** Lasts a little less than a second. */
    void drumRoll() {
        vibrate(0, 25, 45, 25, 45, 25, 45, 25, 45, 25, 45, 25, 45, 25, 45, 25, 45, 160);
        if (!audible(Settings.SOUND)) return;
        if (drum == null) drum = track(drumSamples(), false);
        if (drum == null) return;
        drum.stop();
        drum.reloadStaticData();
        drum.play();
    }

    void startMusic() {
        if (!audible(Settings.MUSIC) || music != null) return;
        music = track(musicSamples(), true);
        if (music != null) music.play();
    }

    void stopMusic() {
        if (music != null) music.release();
        music = null;
    }

    private boolean audible(String setting) {
        return Settings.on(setting) && audio.getRingerMode() == AudioManager.RINGER_MODE_NORMAL;
    }

    private static AudioTrack track(short[] samples, boolean loop) {
        try {
            AudioTrack track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(samples.length * 2)
                    .build();
            track.write(samples, 0, samples.length);
            if (loop) track.setLoopPoints(0, samples.length, -1);
            return track;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static short[] drumSamples() {
        short[] samples = new short[(int) (RATE * 0.95)];
        Random random = new Random(3);
        int stroke = RATE / 24;
        double low = 0;
        for (int i = 0; i < samples.length; i++) {
            boolean last = i >= RATE * 0.8;
            double since = last ? i - RATE * 0.8 : i % stroke;
            double fade = Math.exp(-since / (last ? 1800 : 380));
            double rise = last ? 1 : 0.25 + 0.6 * i / (RATE * 0.8);
            low += (random.nextDouble() * 2 - 1 - low) * 0.45;
            double skin = Math.sin(2 * Math.PI * (last ? 120 : 185) * since / RATE);
            samples[i] = (short) (11000 * fade * rise * (0.6 * low + 0.4 * skin));
        }
        return samples;
    }

    /** Eight bars of plucked notes over a simple bass, quiet enough to talk over. */
    private static short[] musicSamples() {
        int step = RATE * 60 / 112 / 2;
        int[] chords = {0, 0, -3, -3, 5, 5, 7, 7};
        int[][] patterns = {{0, 4, 7, 12, 7, 4, 9, 7}, {12, 7, 4, 7, 14, 12, 7, 4}};
        short[] samples = new short[step * 64];
        for (int bar = 0; bar < 8; bar++) {
            for (int beat = 0; beat < 8; beat++) {
                int at = (bar * 8 + beat) * step;
                if ((bar * 3 + beat) % 5 != 4) note(samples, at, 60 + chords[bar] + patterns[bar % 2][beat], 1500, 0.22);
                if (beat % 4 == 0) note(samples, at, 36 + chords[bar], 2600, 0.4);
                if (beat == 3 || beat == 6) note(samples, at, 43 + chords[bar], 1700, 0.3);
            }
        }
        return samples;
    }

    /** The tail of the last notes goes back to the start, so that the loop has no gap. */
    private static void note(short[] samples, int at, int midi, double volume, double seconds) {
        double frequency = 440 * Math.pow(2, (midi - 69) / 12.0);
        int length = (int) (RATE * seconds * 4);
        for (int i = 0; i < length; i++) {
            double t = i / (double) RATE;
            double wave = Math.sin(2 * Math.PI * frequency * t) + 0.35 * Math.sin(4 * Math.PI * frequency * t);
            double envelope = Math.min(1, i / 90.0) * Math.exp(-t / seconds) * Math.min(1, (length - i) / 200.0);
            samples[(at + i) % samples.length] += (short) (volume * envelope * wave);
        }
    }

    private void play(int tone, int duration) {
        if (tones != null && Settings.on(Settings.SOUND)) tones.startTone(tone, duration);
    }

    private void vibrate(long... pattern) {
        if (vibrator != null && vibrator.hasVibrator() && Settings.on(Settings.VIBRATION)) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
        }
    }
}
