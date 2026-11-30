package com.ff9recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.View;

/**
 * Vibrate when pressed (Settings > On-screen controls, as FF7Recomp's GitHub #98): the on-screen
 * buttons and the panels' buttons all tap through here. System: Android's own touch-vibration
 * setting decides (it is off on many phones). Always: a short click from the motor whatever that
 * setting says. Off: never.
 *
 * As FF7Recomp's GitHub #99: View.performHapticFeedback and a vibration without attributes are
 * touch / unknown usage, which Android drops while Power saving is on. On Android 13+ the click
 * plays as USAGE_PHYSICAL_EMULATION (virtual controls standing in for physical ones), which plays
 * in battery saver; System still asks Android's touch-vibration setting first.
 */
final class Haptics {
    static final int SYSTEM = 0, ALWAYS = 1, OFF = 2;
    private static volatile int mode = SYSTEM;

    static void setMode(int m) { mode = m == ALWAYS || m == OFF ? m : SYSTEM; }
    static int mode() { return mode; }
    private static Vibrator vibrator;

    private static Vibrator vibrator(Context app) {
        if (vibrator != null) return vibrator;
        Vibrator v = null;
        if (Build.VERSION.SDK_INT >= 31) {
            android.os.VibratorManager vm = (android.os.VibratorManager) app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            if (vm != null) v = vm.getDefaultVibrator();
        }
        if (v == null) v = (Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE);
        if (v != null && v.hasVibrator()) vibrator = v;
        return vibrator;
    }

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
        Context app = v.getContext().getApplicationContext();
        if (m == SYSTEM) {
            if (Build.VERSION.SDK_INT < 33) { v.performHapticFeedback(constant); return; }
            int on = 1;
            try { on = Settings.System.getInt(app.getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1); }
            catch (RuntimeException ignored) { }
            if (on == 0) return;
        }
        Vibrator vib = vibrator(app);
        if (vib == null) { v.performHapticFeedback(constant); return; }
        VibrationEffect click;
        try { click = VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK); }
        catch (RuntimeException e) { click = VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE); }
        try {
            if (Build.VERSION.SDK_INT >= 33)
                vib.vibrate(click, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_PHYSICAL_EMULATION));
            else
                vib.vibrate(click);
        } catch (RuntimeException e) {
            try { vib.vibrate(VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE)); } catch (RuntimeException ignored) { }
        }
    }
}
