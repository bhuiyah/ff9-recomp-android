package com.ff9recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.View;

/**
 * Vibrate when pressed (Settings > On-screen controls, as FF7Recomp's GitHub #98): the on-screen
 * buttons and the panels' buttons all tap through here. System: Android's own touch-vibration
 * setting decides (it is off on many phones). Always: a short click from the motor whatever that
 * setting says. Off: never.
 */
final class Haptics {
    static final int SYSTEM = 0, ALWAYS = 1, OFF = 2;
    private static volatile int mode = SYSTEM;

    static void setMode(int m) { mode = m == ALWAYS || m == OFF ? m : SYSTEM; }
    static int mode() { return mode; }

    /** The launcher's "touch_haptic" setting, or the older "touch_vibrate" tick (GitHub #44: off = Off). */
    static int saved(SharedPreferences p) {
        if (!p.contains("touch_haptic") && !p.getBoolean("touch_vibrate", true)) p.edit().putInt("touch_haptic", OFF).apply();
        return p.getInt("touch_haptic", SYSTEM);
    }

    /** A press on v; constant: the HapticFeedbackConstants value for the system setting's way. */
    static void tap(View v, int constant) {
        if (v == null) return;
        int m = mode;
        if (m == OFF) return;
        if (m == SYSTEM) { v.performHapticFeedback(constant); return; }
        Vibrator vib = (Vibrator) v.getContext().getApplicationContext().getSystemService(Context.VIBRATOR_SERVICE);
        if (vib == null || !vib.hasVibrator()) { v.performHapticFeedback(constant); return; }
        try {
            vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK));
        } catch (RuntimeException e) {
            try { vib.vibrate(VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE)); } catch (RuntimeException ignored) { }
        }
    }
}
