package app.syncwave.lan;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.media.projection.*;
import android.net.wifi.WifiManager;
import android.os.*;
import android.widget.Toast;
import android.view.KeyEvent;
import java.io.*;
import java.net.BindException;
import java.util.concurrent.*;
import syncwave.SyncServer;

public final class RoomService extends Service implements SyncServer.Platform {
    static final String FINISH = "app.syncwave.lan.END", STOP_LIVE = "app.syncwave.lan.STOP_LIVE";
    static final String CHANNEL = "listening";
    private static final int FOREGROUND_ID = 51;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    volatile SyncServer server;
    volatile boolean failed;
    Runnable onEnd;
    private volatile boolean disposed;
    private AudioManager audio;
    private WifiManager.MulticastLock multicast;
    private PowerManager.WakeLock shareWake;
    private PowerManager.WakeLock rxWake;
    private MediaProjection projection;
    private PlaybackCapture capture;
    private volatile NativeReceiver receiver;
    private boolean linked;
    private volatile boolean allowKeys;
    private int lastLevel = -1;
    private final Local binder = new Local();

    public final class Local extends Binder { RoomService get() { return RoomService.this; } }
    @Override public syncwave.MusicStore musicStore() {
        return new AndroidMusicStore(new File(getNoBackupFilesDir(),"music"));
    }
    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL,"同步房间",NotificationManager.IMPORTANCE_LOW));
        foreground(false);
        audio = getSystemService(AudioManager.class);
        worker.execute(() -> {
            try {
                File folder = new File(getCacheDir(),"music");
                if (!folder.exists() && !folder.mkdirs()) throw new IOException();
                clearOldAudio(folder);
                SyncServer room;
                try { room = new SyncServer(this,folder,8765,false); }
                catch (BindException e) { room = new SyncServer(this,folder,0,false); }
                server = room;
                if (disposed) room.close();
            } catch (Exception e) { failed = true; }
        });
    }

    // Sessions interrupted by process termination can leave cache files behind.
    private static void clearOldAudio(File folder) {
        File[] sessions = folder.listFiles();
        if (sessions == null) return;
        for (File session : sessions) {
            if (!session.getName().matches("room-[\\w-]+") || !session.isDirectory()) continue;
            File[] files = session.listFiles();
            if (files != null) for (File file : files) {
                if (file.getName().matches("sw-\\d+\\.media") && file.isFile()) file.delete();
            }
            session.delete();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && FINISH.equals(intent.getAction())) end();
        else if (intent != null && STOP_LIVE.equals(intent.getAction())) stopSharing();
        return START_NOT_STICKY;
    }

    private PendingIntent action(String action, int request) {
        return PendingIntent.getService(this,request,new Intent(this,RoomService.class).setAction(action),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void foreground(boolean sharing) {
        PendingIntent open = PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder n = new Notification.Builder(this,CHANNEL)
            .setContentTitle(sharing ? "SyncWave · 正在转播媒体声音" : "SyncWave · 房间已开启")
            .setContentText(sharing ? "已配对的设备可以听到允许共享的媒体音频" : "点按查看播放器和邀请二维码")
            .setSmallIcon(R.drawable.notification).setContentIntent(open).setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE).setOnlyAlertOnce(true);
        if (sharing) n.addAction(new Notification.Action.Builder(null,"停止转播",action(STOP_LIVE,1)).build());
        n.addAction(new Notification.Action.Builder(null,"结束房间",action(FINISH,2)).build());
        startForeground(FOREGROUND_ID,n.build(),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            | (sharing ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION : 0));
    }

    public boolean android() { return true; }
    public InputStream asset(String path) throws IOException { return getAssets().open("web/" + path); }

    @Override public synchronized void multicast(boolean enabled) {
        if (enabled && multicast == null) {
            WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
            multicast = wifi.createMulticastLock("SyncWave:discovery");
            multicast.setReferenceCounted(false);
            multicast.acquire();
        } else if (!enabled && multicast != null) {
            if (multicast.isHeld()) multicast.release();
            multicast = null;
        }
    }

    private int currentVolume() {
        int max = Math.max(1,audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        return Math.round(100f*audio.getStreamVolume(AudioManager.STREAM_MUSIC)/max);
    }
    @Override public void volume(int percent) {
        main.post(() -> {
            if (capture == null || !linked || disposed) return;
            int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int level = Math.round(max * percent / 100f);
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC,level,0);
                lastLevel = currentVolume();
            } catch (SecurityException e) { server.notice("系统未允许更改本机媒体音量"); }
        });
    }

    private final Runnable volumeCheck = new Runnable() {
        public void run() {
            if (capture == null || !linked || disposed) return;
            int now = currentVolume();
            if (now != lastLevel) { lastLevel = now; server.sourceChanged(now); }
            main.postDelayed(this,280);
        }
    };

    boolean sharing() { return capture != null; }
    @Override public boolean mediaAllowed() { return allowKeys; }
    @Override public void mediaButton(String action) {
        main.post(() -> {
            if (disposed || !allowKeys || capture == null) return;
            int key = action.equals("toggle") ? KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE :
                action.equals("next") ? KeyEvent.KEYCODE_MEDIA_NEXT : KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            try {
                audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,key));
                audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,key));
            } catch (RuntimeException e) { server.notice("当前系统不支持远程媒体控制"); }
        });
    }
    void startSharing(int code, Intent grant, boolean link, boolean keys) {
        if (capture != null || disposed || server == null) return;
        try {
            foreground(true);
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(code,grant);
            if (projection == null) throw new IllegalStateException();
            final MediaProjection active = projection;
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() {
                    if (projection == active) stopSharing();
                }
            },main);
            capture = new PlaybackCapture(projection,server,audio,() -> main.post(() -> {
                if (projection == active) {
                    server.notice("系统停止了媒体音频采集，请重新授权");
                    stopSharing();
                }
            }));
            PowerManager pm = getSystemService(PowerManager.class);
            if (pm != null) {
                shareWake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SyncWave:stream");
                shareWake.acquire(4 * 60 * 60 * 1000L);
            }
            linked = link;
            allowKeys = keys;
            lastLevel = currentVolume();
            server.live(true,linked,lastLevel);
            capture.start();
            if (linked) main.post(volumeCheck);
            Toast.makeText(this,"转播已开启，请打开音乐 App 播放",Toast.LENGTH_LONG).show();
        } catch (RuntimeException e) {
            stopSharing();
            if (server != null) server.notice("无法采集媒体声音，请检查录音和屏幕共享权限");
        }
    }

    void stopSharing() {
        main.removeCallbacks(volumeCheck);
        linked = false;
        allowKeys = false;
        PlaybackCapture c = capture;
        capture = null;
        if (c != null) c.close();
        MediaProjection p = projection;
        projection = null;
        if (p != null) try { p.stop(); } catch (RuntimeException ignored) {}
        if (shareWake != null && shareWake.isHeld()) shareWake.release();
        shareWake = null;
        if (server != null) server.live(false,false,0);
        if (!disposed) foreground(false);
    }

    void end() {
        if (disposed) return;
        dispose();
        if (onEnd != null) onEnd.run();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    synchronized void startNativeReceiver(String host, int port, String pinOrKey, boolean isPin,
                                          String name, double offsetMs, syncwave.UdpReceiverSession.Listener ui) {
        stopNativeReceiver();
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm != null) {
            rxWake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SyncWave:rx");
            rxWake.acquire(4 * 60 * 60 * 1000L);
        }
        try {
            receiver = new NativeReceiver(host, port, pinOrKey, isPin, name, offsetMs, ui,
                () -> new Thread(this::stopNativeReceiver, "sw-rx-stop").start());
        } catch (RuntimeException | Error e) {
            if (rxWake != null && rxWake.isHeld()) rxWake.release();
            rxWake = null;
            throw e;
        }
    }

    synchronized void stopNativeReceiver() {
        NativeReceiver r = receiver;
        receiver = null;
        try {
            if (r != null) r.close();
        } finally {
            if (rxWake != null && rxWake.isHeld()) rxWake.release();
            rxWake = null;
        }
    }

    boolean receiving() { return receiver != null; }

    private void dispose() {
        if (disposed) return;
        disposed = true;
        stopNativeReceiver();
        stopSharing();
        SyncServer current = server;
        if (current != null) worker.execute(current::close);
        worker.shutdown();
    }
    @Override public void onDestroy() { dispose(); super.onDestroy(); }
}
