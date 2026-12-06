package com.studytracker.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "FloatingTimer")
public class FloatingTimerPlugin extends Plugin {

    @PluginMethod
    public void hasPermission(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", Settings.canDrawOverlays(getContext()));
        call.resolve(r);
    }

    @PluginMethod
    public void requestPermission(PluginCall call) {
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getContext().getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(i);
        call.resolve();
    }

    /** show({ elapsedMs: number, running: boolean }) - also used to re-sync after pause/resume */
    @PluginMethod
    public void show(PluginCall call) {
        if (!Settings.canDrawOverlays(getContext())) {
            call.reject("no_permission");
            return;
        }
        Intent i = new Intent(getContext(), FloatingTimerService.class);
        i.setAction(FloatingTimerService.ACTION_SHOW);
        i.putExtra("elapsedMs", call.getDouble("elapsedMs", 0.0).longValue());
        i.putExtra("running", call.getBoolean("running", false));
        ContextCompat.startForegroundService(getContext(), i);
        call.resolve();
    }

    @PluginMethod
    public void hide(PluginCall call) {
        FloatingTimerService.requestStop();
        call.resolve();
    }

    /** Returns pause/resume/stop done on the overlay while the app was in the background, then clears it. */
    @PluginMethod
    public void getPending(PluginCall call) {
        SharedPreferences sp = getContext().getSharedPreferences("ft", Context.MODE_PRIVATE);
        JSObject r = new JSObject();
        boolean changed = sp.getBoolean("changed", false);
        r.put("changed", changed);
        if (changed) {
            r.put("stopped", sp.getBoolean("stopped", false));
            r.put("elapsedMs", sp.getLong("baseMs", 0L));
            r.put("running", sp.getBoolean("running", false));
            r.put("at", sp.getLong("syncEpoch", 0L));
            sp.edit().clear().apply();
        }
        call.resolve(r);
    }

    // The overlay appears only while the app is in the background.
    @Override protected void handleOnPause()  { FloatingTimerService.setForeground(false); }
    @Override protected void handleOnResume() { FloatingTimerService.setForeground(true); }
}
