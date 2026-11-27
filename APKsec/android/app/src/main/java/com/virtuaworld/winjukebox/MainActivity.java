package com.virtuaworld.winjukebox;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        registerPlugin(JukeBoxPlugin.class);
    }

    @Override
    public void onResume() {
        super.onResume();
        requestBatteryExemption();
    }

    private void requestBatteryExemption() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            boolean isIgnoring = (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName()));
            
            // Log for debugging
            if (JukeBoxPlugin.instance != null) {
                JukeBoxPlugin.instance.sendNativeLog("Battery Optimization status: " + (isIgnoring ? "UNRESTRICTED" : "OPTIMIZED (Action Required)"));
            }

            if (pm != null && !isIgnoring) {
                Intent intent = new Intent();
                intent.setAction(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                intent.setData(Uri.parse("package:" + getPackageName()));
                try {
                    startActivity(intent);
                } catch (Exception e) {
                    // Fallback if the action is not supported
                }
            }
        }
    }
}
