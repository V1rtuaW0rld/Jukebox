package com.virtuaworld.winjukebox;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import androidx.core.app.ActivityCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "JukeBox")
public class JukeBoxPlugin extends Plugin {

    public static JukeBoxPlugin instance;
    private String pendingTitle;
    private String pendingArtist;
    private String pendingAlbum;
    private String pendingCover;

    @Override
    public void load() {
        super.load();
        instance = this;
    }

    public void notifyTrackFinished() {
        notifyListeners("trackFinished", new JSObject());
    }

    public void sendNativeLog(String msg) {
        JSObject data = new JSObject();
        data.put("message", msg);
        notifyListeners("nativeLog", data);
    }

    @PluginMethod
    public void play(PluginCall call) {
        String url = call.getString("url");
        String apiBaseUrl = call.getString("apiBaseUrl"); // ADDED
        String trackId = call.getString("trackId"); // ADDED
        
        if (url == null) {
            call.reject("URL required");
            return;
        }

        if (JukeBoxService.instance != null) {
            if (apiBaseUrl != null) JukeBoxService.instance.setServerUrl(apiBaseUrl);
            JukeBoxService.instance.playUrl(url, trackId);
            call.resolve();
        } else {
            // Start the service and pass the URLs + pending metadata via Intent
            Intent intent = new Intent(getContext(), JukeBoxService.class);
            intent.putExtra("playUrl", url);
            if (apiBaseUrl != null) intent.putExtra("apiBaseUrl", apiBaseUrl);
            if (trackId != null) intent.putExtra("trackId", trackId);
            if (pendingTitle != null) intent.putExtra("title", pendingTitle);
            if (pendingArtist != null) intent.putExtra("artist", pendingArtist);
            if (pendingAlbum != null) intent.putExtra("album", pendingAlbum);
            if (pendingCover != null) intent.putExtra("cover", pendingCover);
            
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                getContext().startForegroundService(intent);
            } else {
                getContext().startService(intent);
            }

            call.resolve(new JSObject().put("status", "starting"));
        }
    }

    @PluginMethod
    public void pause(PluginCall call) {
        if (JukeBoxService.instance != null) {
            JukeBoxService.instance.pause();
        }
        call.resolve();
    }

    @PluginMethod
    public void stop(PluginCall call) {
        if (JukeBoxService.instance != null) {
            JukeBoxService.instance.stopStreaming();
        }
        call.resolve();
    }

    @PluginMethod
    public void resume(PluginCall call) {
        if (JukeBoxService.instance != null) {
            JukeBoxService.instance.resume();
        }
        call.resolve();
    }

    @PluginMethod
    public void setMetadata(PluginCall call) {
        String title = call.getString("title");
        String artist = call.getString("artist");
        String album = call.getString("album");
        String cover = call.getString("cover"); // URL
        this.pendingTitle = title;
        this.pendingArtist = artist;
        this.pendingAlbum = album;
        this.pendingCover = cover;

        if (JukeBoxService.instance != null) {
            JukeBoxService.instance.updateMetadata(title, artist, album, cover);
        }
        call.resolve();
    }

    @PluginMethod
    public void getPosition(PluginCall call) {
        JSObject ret = new JSObject();
        if (JukeBoxService.instance != null) {
            ret.put("pos", JukeBoxService.instance.getPosition());
            ret.put("duration", JukeBoxService.instance.getDuration());
            ret.put("isPlaying", JukeBoxService.instance.isPlaying());
            ret.put("pausedByFocus", JukeBoxService.instance.isPausedByAudioFocus());
            ret.put("isPreparing", JukeBoxService.instance.isPreparing());
        } else {
            ret.put("pos", 0);
            ret.put("isPlaying", false);
            ret.put("pausedByFocus", false);
            ret.put("isPreparing", false);
        }
        call.resolve(ret);
    }

    @PluginMethod
    public void seek(PluginCall call) {
        Double pos = call.getDouble("pos"); // seconds
        if (JukeBoxService.instance != null && pos != null) {
            JukeBoxService.instance.seekTo((long) (pos * 1000));
        }
        call.resolve();
    }

    @PluginMethod
    public void setServerUrl(PluginCall call) {
        String url = call.getString("url");
        if (JukeBoxService.instance != null && url != null) {
            JukeBoxService.instance.setServerUrl(url);
        }
        call.resolve();
    }

    @PluginMethod
    public void requestBatteryExemption(PluginCall call) {
        boolean ignoring = true;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    ignoring = pm.isIgnoringBatteryOptimizations(getContext().getPackageName());
                }
            }
            final boolean needBattery = !ignoring;
            getActivity().runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        if (ActivityCompat.checkSelfPermission(getContext(), Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            ActivityCompat.requestPermissions(getActivity(), new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
                        }
                    }
                    if (needBattery && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                        intent.setData(Uri.parse("package:" + getContext().getPackageName()));
                        getActivity().startActivity(intent);
                    }
                } catch (Exception ex) {
                    Log.w("JukeBoxPlugin", "UI permission request failed", ex);
                }
            });
        } catch (Exception e) {
            Log.w("JukeBoxPlugin", "Battery exemption request failed", e);
        }
        JSObject ret = new JSObject();
        ret.put("ignoringBattery", ignoring);
        call.resolve(ret);
    }
}
