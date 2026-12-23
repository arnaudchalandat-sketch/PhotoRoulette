package org.francestudent.photoroulette;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Short sounds and vibrations. Sounds follow the silent mode of the phone. */
final class Effects {
    private final Vibrator vibrator;
    private ToneGenerator tones;

    Effects(Context context) {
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

    private void play(int tone, int duration) {
        if (tones != null && Settings.on(Settings.SOUND)) tones.startTone(tone, duration);
    }

    private void vibrate(long... pattern) {
        if (vibrator != null && vibrator.hasVibrator() && Settings.on(Settings.VIBRATION)) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
        }
    }
}
