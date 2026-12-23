package org.francestudent.photoroulette;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Sounds, computed by the app, and vibrations. The volume is the one of the media, as in other games. */
final class Effects {
    private static final int RATE = 22050;

    private final AudioManager audio;
    private final Vibrator vibrator;
    /** A few copies of the click, so that fast ones can overlap. */
    private final Map<String, AudioTrack[]> tracks = new HashMap<>();
    private final Map<String, Integer> turns = new HashMap<>();
    private AudioTrack music;
    /** Talking to the sound system takes a few milliseconds: never on the display thread, and always in order. */
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    private final AtomicBoolean clicking = new AtomicBoolean();
    private long buzzedAt;

    Effects(Context context) {
        audio = context.getSystemService(AudioManager.class);
        vibrator = context.getSystemService(Vibrator.class);
        worker.allowCoreThreadTimeOut(true);
    }

    void round() {
        play("round", 1);
        vibrate(0, 40);
    }

    void win() {
        play("win", 1);
        vibrate(0, 50, 70, 50, 70, 120);
    }

    void lose() {
        play("lose", 1);
        vibrate(0, 250);
    }

    void tick() {
        play("tick", 1);
    }

    void nudge() {
        play("nudge", 1);
        vibrate(0, 120, 80, 120, 80, 250);
    }

    /** One peg of the wheel on the home page. */
    void click(float strength) {
        // At full speed, a click that would come late is dropped.
        if (!clicking.compareAndSet(false, true)) return;
        worker.execute(() -> {
            clicking.set(false);
            sound("click", 0.3f + 0.7f * strength);
            long now = SystemClock.uptimeMillis();
            if (now - buzzedAt < 45 || vibrator == null || !vibrator.hasVibrator() || !Settings.on(Settings.VIBRATION)) return;
            buzzedAt = now;
            vibrator.vibrate(VibrationEffect.createOneShot(8, 40 + (int) (120 * strength)));
        });
    }

    void wheelStopped() {
        play("stop", 1);
        vibrate(0, 40, 60, 90);
    }

    /** Why nothing can be heard, or null. */
    String silence() {
        if (!Settings.on(Settings.SOUND) && !Settings.on(Settings.MUSIC)) return null;
        if (audio.getRingerMode() == AudioManager.RINGER_MODE_SILENT) {
            return T.s("Pas de son : ton téléphone est en silencieux.", "No sound: your phone is silent.");
        }
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 0 ? null
                : T.s("Pas de son : monte le volume des médias.", "No sound: turn the media volume up.");
    }

    /** Lasts a little less than a second. */
    void drumRoll() {
        vibrate(0, 25, 45, 25, 45, 25, 45, 25, 45, 25, 45, 25, 45, 25, 45, 25, 45, 160);
        play("drum", 1);
    }

    void startMusic() {
        worker.execute(this::openMusic);
    }

    private void openMusic() {
        if (!audible(Settings.MUSIC) || music != null) return;
        music = track(musicSamples(), true);
        if (music != null) music.play();
    }

    void stopMusic() {
        worker.execute(this::closeMusic);
    }

    private void closeMusic() {
        if (music != null) music.release();
        music = null;
    }

    private boolean audible(String setting) {
        return Settings.on(setting) && audio.getRingerMode() != AudioManager.RINGER_MODE_SILENT;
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

    private void play(String name, float volume) {
        worker.execute(() -> sound(name, volume));
    }

    private void sound(String name, float volume) {
        if (!audible(Settings.SOUND)) return;
        AudioTrack[] copies = tracks.computeIfAbsent(name, key -> new AudioTrack["click".equals(key) ? 6 : 1]);
        int turn = turns.merge(name, 1, Integer::sum) % copies.length;
        if (copies[turn] == null) copies[turn] = track(samples(name), false);
        AudioTrack track = copies[turn];
        if (track == null) return;
        track.stop();
        track.reloadStaticData();
        track.setVolume(volume);
        track.play();
    }

    /** Tunes are pairs: start in milliseconds, then note. */
    private static short[] samples(String name) {
        switch (name) {
            case "drum": return drumSamples();
            case "click": return clickSamples();
            case "tick": return tune(5000, 0.05, 0, 84);
            case "round": return tune(5500, 0.14, 0, 67, 110, 74);
            case "win": return tune(5500, 0.18, 0, 72, 90, 76, 180, 79, 270, 84);
            case "lose": return tune(5500, 0.2, 0, 60, 170, 55, 340, 48);
            case "nudge": return tune(7000, 0.05, 0, 76, 110, 76, 220, 76, 400, 83);
            default: return tune(5500, 0.22, 0, 76, 120, 83);
        }
    }

    private static short[] tune(double volume, double seconds, int... notes) {
        short[] samples = new short[(int) (RATE * (notes[notes.length - 2] / 1000.0 + seconds * 4)) + 1];
        for (int i = 0; i < notes.length; i += 2) note(samples, RATE * notes[i] / 1000, notes[i + 1], volume, seconds);
        return samples;
    }

    /** Plastic pointer against a peg. */
    private static short[] clickSamples() {
        short[] samples = new short[RATE / 25];
        Random random = new Random(5);
        for (int i = 0; i < samples.length; i++) {
            double t = i / (double) RATE;
            double wave = 0.6 * Math.sin(2 * Math.PI * 1500 * t) + 0.3 * Math.sin(2 * Math.PI * 640 * t)
                    + 0.4 * (random.nextDouble() * 2 - 1);
            samples[i] = (short) (15000 * Math.exp(-t / 0.005) * wave);
        }
        return samples;
    }

    private void vibrate(long... pattern) {
        worker.execute(() -> {
            if (vibrator != null && vibrator.hasVibrator() && Settings.on(Settings.VIBRATION)) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
            }
        });
    }
}
