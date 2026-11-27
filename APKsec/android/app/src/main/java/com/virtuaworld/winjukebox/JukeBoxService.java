package com.virtuaworld.winjukebox;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.media.MediaBrowserServiceCompat;
import androidx.media.session.MediaButtonReceiver;

import android.net.wifi.WifiManager;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import org.json.JSONObject;
import android.os.Handler;
import android.os.Looper;
import android.net.Uri;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class JukeBoxService extends MediaBrowserServiceCompat implements AudioManager.OnAudioFocusChangeListener {

    private static final String CHANNEL_ID = "WinJukeBoxChannel";
    private static final int NOTIFICATION_ID = 42;
    private static final String TAG = "JukeBoxService";

    private MediaSessionCompat mediaSession;
    private PlaybackStateCompat.Builder stateBuilder;
    private MediaPlayer mediaPlayer;
    private NotificationManager notificationManager;
    private AudioManager audioManager;
    private PowerManager.WakeLock wakeLock;

    // Metadata
    private String currentTitle = "WinJukeBox";
    private String currentArtist = "Ready";
    private String currentAlbum = "";
    private Bitmap currentCover = null;
    private String currentUrl = "";

    // Sync state
    private String apiBaseUrl = null;
    private String currentServerTrackId = null;
    private String lastFinishedTrackId = null; // To avoid immediate re-play of same song
    private long lastCompletionTime = 0; // Timestamp of last onCompletion
    private long lastPlayRequestTime = 0; // Timestamp of last playUrl call
    private ScheduledExecutorService scheduler;
    private WifiManager.WifiLock wifiLock;

    // Singleton for Plugin Access (Simple Bridge)
    public static JukeBoxService instance;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;

        // Wifi Lock
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "WinJukeBox:WifiLock");
        wifiLock.acquire();

        // 1. Audio Manager & Focus
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        // 2. Wake Lock (Cpu)
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WinJukeBox:AudioLock");

        // 3. Media Session
        mediaSession = new MediaSessionCompat(this, TAG);
        mediaSession.setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS |
                        MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);

        stateBuilder = new PlaybackStateCompat.Builder()
                .setActions(
                        PlaybackStateCompat.ACTION_PLAY |
                                PlaybackStateCompat.ACTION_PAUSE |
                                PlaybackStateCompat.ACTION_PLAY_PAUSE |
                                PlaybackStateCompat.ACTION_STOP |
                                PlaybackStateCompat.ACTION_SEEK_TO);

        mediaSession.setPlaybackState(stateBuilder.build());
        mediaSession.setCallback(new MediaSessionCallback());
        setSessionToken(mediaSession.getSessionToken());

        // 4. Media Player
        initMediaPlayer();

        // 5. Notification Channel
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Essential to prevent crash when started via startForegroundService
        // We must call startForeground within 5 seconds.
        if (intent != null) {
            // Check for initial play commands
            String apiUrl = intent.getStringExtra("apiBaseUrl");
            String pUrl = intent.getStringExtra("playUrl");
            String tId = intent.getStringExtra("trackId");
            
            if (apiUrl != null) {
                setServerUrl(apiUrl);
            }
            if (pUrl != null) {
                playUrl(pUrl, tId);
            }

            // Handle media buttons if they come here (optional)
            MediaButtonReceiver.handleIntent(mediaSession, intent);
        }

        // Show "Ready" notification to satisfy Foreground requirement
        showNotification(false);

        return START_NOT_STICKY;
    }

    // State
    private boolean isPrepared = false;
    private long pendingSeekPos = -1;

    private void initMediaPlayer() {
        mediaPlayer = new MediaPlayer();
        mediaPlayer.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        mediaPlayer.setAudioAttributes(
                new AudioAttributes.Builder()
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .build());

        mediaPlayer.setOnPreparedListener(mp -> {
            isPrepared = true;
            mp.start();
            if (pendingSeekPos != -1) {
                mp.seekTo((int) pendingSeekPos);
                pendingSeekPos = -1;
            }
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING);
            showNotification(true);
        });

        mediaPlayer.setOnCompletionListener(mp -> {
            isPrepared = false;
            mediaPlayer.reset(); // Crucial to prevent accidental repeat/resume
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED);
            showNotification(false);
            
            // Mark as finished to prevent watchdog from restarting it
            lastFinishedTrackId = currentServerTrackId;
            lastCompletionTime = System.currentTimeMillis();
            sendNativeLog("Track " + lastFinishedTrackId + " finished. Locking ID for 3s.");
            
            // PROACTIVE NEXT: Tell the server we finished!
            if (apiBaseUrl != null && currentServerTrackId != null) {
                sendNativeLog("Track Finished. Requesting NEXT from server...");
                new Thread(() -> {
                    try {
                        URL url = new URL(apiBaseUrl + "/next?current_id=" + currentServerTrackId);
                        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                        conn.setRequestProperty("User-Agent", "WinJukeBoxAPK_jk_live_9f2e4b1a8c7d5e3f0b2a4c6e8d0f1a3c5b7e9d1f3a5c7e9b0d2f4a6c8e0d2f4");
                        conn.connect();
                        conn.getInputStream().close(); // Trigger the request
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }).start();
            }

            if (JukeBoxPlugin.instance != null) {
                JukeBoxPlugin.instance.notifyTrackFinished();
            }
        });

        mediaPlayer.setOnErrorListener((mp, what, extra) -> {
            isPrepared = false;
            updatePlaybackState(PlaybackStateCompat.STATE_ERROR);
            return true; // Handled
        });
    }

    // --- PUBLIC API FOR PLUGIN ---

    public void setServerUrl(String url) {
        this.apiBaseUrl = url;
        startSyncLoop();
    }

    private void startSyncLoop() {
        if (scheduler == null) {
            scheduler = Executors.newSingleThreadScheduledExecutor();
            scheduler.scheduleAtFixedRate(this::pollServer, 0, 2, TimeUnit.SECONDS);
            sendNativeLog("Native Sync Loop Started");
        }
    }

    private void pollServer() {
        if (apiBaseUrl == null || apiBaseUrl.isEmpty()) return;
        
        try {
            URL url = new URL(apiBaseUrl + "/status");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setUseCaches(false); // NO CACHE
            conn.setDefaultUseCaches(false);
            conn.setRequestProperty("User-Agent", "WinJukeBoxAPK_jk_live_9f2e4b1a8c7d5e3f0b2a4c6e8d0f1a3c5b7e9d1f3a5c7e9b0d2f4a6c8e0d2f4");
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(3000);
            
            BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) builder.append(line);
            reader.close();
            
            String result = builder.toString();
            handleSyncResult(result);
            
        } catch (Exception e) {
            // ignore
        }
    }

    private void handleSyncResult(String result) {
        try {
            JSONObject status = new JSONObject(result);
            if (!status.has("track") || status.isNull("track")) return;
            
            JSONObject track = status.getJSONObject("track");
            String newTrackId = track.optString("id");
            
            if (newTrackId != null && !newTrackId.isEmpty() && !newTrackId.equals(currentServerTrackId)) {
                sendNativeLog("New Track Detected: " + newTrackId);
                currentServerTrackId = newTrackId; // Update IMMEDIATELY in background thread
                lastFinishedTrackId = null; // Clear the finished marker as we have a new track
                
                // Switch thread to main for UI/Player updates
                new Handler(Looper.getMainLooper()).post(() -> {
                    String streamUrl = "";
                    if (newTrackId.startsWith("folder_")) {
                        streamUrl = apiBaseUrl + "/stream/folder/" + newTrackId.split("_")[1];
                    } else {
                        streamUrl = apiBaseUrl + "/stream/track/" + newTrackId;
                    }
                    
                    String title = track.optString("title", "Unknown");
                    String artist = track.optString("artist", "Unknown");
                    String album = track.optString("album", "Unknown");
                    String coverPath = track.optString("cover_path", "");
                    String coverUrl = (coverPath.startsWith("http")) ? coverPath : 
                                     apiBaseUrl + (coverPath.startsWith("/") ? coverPath : "/" + coverPath);
                    
                    updateMetadata(title, artist, album, coverUrl);
                    playUrl(streamUrl, newTrackId);
                    
                    double pos = status.optDouble("pos", 0);
                    seekTo((long)(pos * 1000));
                });
            } else if (newTrackId != null && newTrackId.equals(currentServerTrackId)) {
                // WATCHDOG: If we are supposed to be playing but we stopped (error or end)
                if (lastFinishedTrackId != null && lastFinishedTrackId.equals(newTrackId)) {
                    double serverPos = status.optDouble("pos", 0);
                    if (serverPos < 5.0) {
                        // The server actually RE-STARTED the same track (Repeat mode)
                        lastFinishedTrackId = null; 
                    } else {
                        return; // Still waiting for server to advance, ignore watchdog
                    }
                }

                new Handler(Looper.getMainLooper()).post(() -> {
                    if (mediaPlayer != null && !mediaPlayer.isPlaying() && !status.optBoolean("paused", false)) {
                        double serverPos = status.optDouble("pos", 0);
                        double duration = status.optDouble("duration", 0);
                        
                        // ONLY RECOVER IF:
                        // 1. We are NOT near the end of the song (grace period of 10s)
                        // 2. AND we have a valid URL
                        if (serverPos > 1.0 && (duration == 0 || serverPos < duration - 10.0)) {
                            sendNativeLog("Watchdog: Recovering " + currentServerTrackId + " at " + serverPos + "s");
                            playUrl(currentUrl, currentServerTrackId);
                            seekTo((long)(serverPos * 1000));
                        } else {
                            // We are near the end, let's just wait for the next track
                            // sendNativeLog("Watchdog: Near end (" + serverPos + "/" + duration + "), waiting...");
                        }
                    }
                });
            }
        } catch (Exception e) {
            // ignore
        }
    }

    private void sendNativeLog(String msg) {
        new Handler(Looper.getMainLooper()).post(() -> {
            if (JukeBoxPlugin.instance != null) {
                JukeBoxPlugin.instance.sendNativeLog(msg);
            }
        });
    }

    public void playUrl(String url, String trackId) {
        if (url == null || url.isEmpty())
            return;
            
        // Anti-hiccup: don't restart a track that just finished unless it's a NEW request
        // We use a temporal lock of 3 seconds to absorb all race conditions (JS vs Java)
        if (trackId != null && trackId.equals(lastFinishedTrackId)) {
            long delta = System.currentTimeMillis() - lastCompletionTime;
            if (delta < 3000) {
                sendNativeLog("Anti-Hiccup: Blocking replay of " + trackId + " (Delta: " + delta + "ms)");
                return;
            }
        }

        // Anti-conflict: if we are already starting/playing this exact track, ignore
        long now = System.currentTimeMillis();
        if (trackId != null && trackId.equals(currentServerTrackId)) {
            if (now - lastPlayRequestTime < 1000) {
                return;
            }
        }
            
        sendNativeLog("PlayUrl (Native) -> " + trackId);
        lastPlayRequestTime = now;
        currentUrl = url;
        if (trackId != null) {
            currentServerTrackId = trackId;
        }
        pendingSeekPos = -1; // Reset pending seek

        if (requestAudioFocus()) {
            try {
                mediaPlayer.reset();
                isPrepared = false; // Reset prepared state
                
                // --- BYPASS OAUTH VIA USER-AGENT ---
                Map<String, String> headers = new HashMap<>();
                headers.put("User-Agent", "WinJukeBoxAPK_jk_live_9f2e4b1a8c7d5e3f0b2a4c6e8d0f1a3c5b7e9d1f3a5c7e9b0d2f4a6c8e0d2f4");
                
                mediaPlayer.setDataSource(getApplicationContext(), Uri.parse(url), headers);
                mediaPlayer.prepareAsync();

                if (!wakeLock.isHeld())
                    wakeLock.acquire();

                // Start Foreground Immediately to prevent killing
                showNotification(true);

            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public void pause() {
        if (isPrepared && mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED);
            showNotification(false);
            if (wakeLock.isHeld())
                wakeLock.release();
        }
    }

    public void resume() {
        // Anti-hiccup: don't allow resume if we just finished a track
        long delta = System.currentTimeMillis() - lastCompletionTime;
        if (delta < 3000) {
            sendNativeLog("Anti-Hiccup: Blocking resume during 3s lock");
            return;
        }

        if (requestAudioFocus() && isPrepared && !mediaPlayer.isPlaying()) {
            mediaPlayer.start();
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING);
            showNotification(true);
            if (!wakeLock.isHeld())
                wakeLock.acquire();
        }
    }

    public void seekTo(long pos) {
        if (mediaPlayer != null) {
            if (isPrepared) {
                mediaPlayer.seekTo((int) pos);
                updatePlaybackState(
                        mediaPlayer.isPlaying() ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED);
            } else {
                pendingSeekPos = pos;
            }
        }
    }

    public double getPosition() {
        if (mediaPlayer != null) {
            return mediaPlayer.getCurrentPosition() / 1000.0;
        }
        return 0;
    }

    public double getDuration() {
        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
            return mediaPlayer.getDuration() / 1000.0;
        }
        return 0;
    }

    public boolean isPlaying() {
        return mediaPlayer != null && mediaPlayer.isPlaying();
    }

    public void updateMetadata(String title, String artist, String album, String coverUrl) {
        this.currentTitle = title;
        this.currentArtist = artist;
        this.currentAlbum = album;

        MediaMetadataCompat.Builder metaBuilder = new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, album);

        if (currentCover != null) {
            metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, currentCover);
        }

        mediaSession.setMetadata(metaBuilder.build());
        showNotification(mediaPlayer.isPlaying());

        if (coverUrl != null && !coverUrl.isEmpty()) {
            new DownloadCoverTask().execute(coverUrl);
        }
    }

    // --- INTERNAL HELPERS ---

    private void updatePlaybackState(int state) {
        long position = mediaPlayer != null ? mediaPlayer.getCurrentPosition() : 0;
        stateBuilder.setState(state, position, 1.0f);
        mediaSession.setPlaybackState(stateBuilder.build());
    }

    private boolean requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioFocusRequest request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setOnAudioFocusChangeListener(this)
                    .build();
            return audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } else {
            return audioManager.requestAudioFocus(this, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        }
    }

    @Override
    public void onAudioFocusChange(int focusChange) {
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_LOSS:
                pause();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                if (mediaPlayer.isPlaying())
                    pause(); // Ducking logic could go here
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (!mediaPlayer.isPlaying())
                    resume();
                break;
        }
    }

    private class MediaSessionCallback extends MediaSessionCompat.Callback {
        @Override
        public void onPlay() {
            resume();
        }

        @Override
        public void onPause() {
            pause();
        }

        @Override
        public void onStop() {
            pause();
        }

        @Override
        public void onSeekTo(long pos) {
            seekTo(pos);
        }
    }

    private void createNotificationChannel() {
        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Music Playback",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Controls for WinJukeBox");
            channel.setShowBadge(false);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            notificationManager.createNotificationChannel(channel);
        }
    }

    private void showNotification(boolean isPlaying) {
        Notification notification = buildNotification(isPlaying);
        startForeground(NOTIFICATION_ID, notification);
        if (!isPlaying) {
            // We notify to update actions (Pause -> Play),
            // but we STAY in foreground to survive song transitions.
            notificationManager.notify(NOTIFICATION_ID, notification);
        }
    }

    private Notification buildNotification(boolean isPlaying) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID);

        // Standard Metadata
        builder.setContentTitle(currentTitle)
                .setContentText(currentArtist)
                .setSubText(currentAlbum)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setLargeIcon(currentCover)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(isPlaying)
                .setOnlyAlertOnce(true);

        // Actions
        builder.addAction(new NotificationCompat.Action(
                android.R.drawable.ic_media_previous, "Previous",
                MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS)));

        if (isPlaying) {
            builder.addAction(new NotificationCompat.Action(
                    android.R.drawable.ic_media_pause, "Pause",
                    MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_PAUSE)));
        } else {
            builder.addAction(new NotificationCompat.Action(
                    android.R.drawable.ic_media_play, "Play",
                    MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_PLAY)));
        }

        builder.addAction(new NotificationCompat.Action(
                android.R.drawable.ic_media_next, "Next",
                MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_SKIP_TO_NEXT)));

        // Media Style
        builder.setStyle(new androidx.media.app.NotificationCompat.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2)
                .setMediaSession(mediaSession.getSessionToken()));

        // Intent to open app
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pIntent = PendingIntent.getActivity(this, 99, intent, PendingIntent.FLAG_IMMUTABLE);
        builder.setContentIntent(pIntent);

        return builder.build();
    }

    private class DownloadCoverTask extends AsyncTask<String, Void, Bitmap> {
        @Override
        protected Bitmap doInBackground(String... urls) {
            try {
                URL url = new URL(urls[0]);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                // --- BYPASS OAUTH VIA USER-AGENT ---
                conn.setRequestProperty("User-Agent", "WinJukeBoxAPK_jk_live_9f2e4b1a8c7d5e3f0b2a4c6e8d0f1a3c5b7e9d1f3a5c7e9b0d2f4a6c8e0d2f4");
                conn.connect();
                InputStream input = conn.getInputStream();
                return BitmapFactory.decodeStream(input);
            } catch (Exception e) {
                return null;
            }
        }

        @Override
        protected void onPostExecute(Bitmap result) {
            if (result != null) {
                currentCover = result;
                showNotification(mediaPlayer.isPlaying());
            }
        }
    }

    @Nullable
    @Override
    public BrowserRoot onGetRoot(@NonNull String clientPackageName, int clientUid, @Nullable Bundle rootHints) {
        return new BrowserRoot("root", null);
    }

    @Override
    public void onLoadChildren(@NonNull String parentId, @NonNull Result<List<MediaBrowserCompat.MediaItem>> result) {
        result.sendResult(null);
    }

    @Override
    public void onDestroy() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        if (wifiLock != null && wifiLock.isHeld()) {
            wifiLock.release();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (mediaSession != null)
            mediaSession.release();
        if (mediaPlayer != null)
            mediaPlayer.release();
        super.onDestroy();
    }
}
