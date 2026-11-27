package com.virtuaworld.winjukebox;

import android.content.Intent;
import android.util.Log;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "JukeBox")
public class JukeBoxPlugin extends Plugin {

    public static JukeBoxPlugin instance;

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
            // Start the service and pass the URLs via Intent
            Intent intent = new Intent(getContext(), JukeBoxService.class);
            intent.putExtra("playUrl", url);
            if (apiBaseUrl != null) intent.putExtra("apiBaseUrl", apiBaseUrl);
            if (trackId != null) intent.putExtra("trackId", trackId);
            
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
    public void resume(PluginCall call) {
        if (JukeBoxService.instance != null) {
            JukeBoxService.instance.resume();
        }
        call.resolve();
    }

    @PluginMethod
    public void setMetadata(PluginCall call) {
        if (JukeBoxService.instance != null) {
            String title = call.getString("title");
            String artist = call.getString("artist");
            String album = call.getString("album");
            String cover = call.getString("cover"); // URL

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
        } else {
            ret.put("pos", 0);
            ret.put("isPlaying", false);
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
}
