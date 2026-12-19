package app.syncwave.lan;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.util.*;
import syncwave.*;

public final class MainActivity extends Activity {
    private static final int FILES = 11, MIC_PERMISSION = 12, CAPTURE = 13;
    private static final int CALIBRATE_PERMISSION = 14;
    private static final int INSTALL_PERMISSION = 15;
    private Updates updates;
    private boolean resumed, pendingUpdate;
    private final Runnable periodicUpdate = new Runnable() {
        public void run() {
            if (autoUpdate()) checkUpdates(false);
            main.postDelayed(this,12*60*60*1000L);
        }
    };
    private SpeakerCheck check;
    private WebView web;
    private ValueCallback<Uri[]> chooser;
    private RoomService service;
    private String pendingShare, base;
    private boolean linkVolume, linkKeys, bound, asking;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName c, IBinder binder) {
            service = ((RoomService.Local) binder).get();
            service.onEnd = () -> { if (!isFinishing()) finishAndRemoveTask(); };
            loadWhenReady();
        }
        @Override public void onServiceDisconnected(ComponentName c) {
            service = null;
            if (!isFinishing()) finishAndRemoveTask();
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.rgb(13,13,13));
        getWindow().setNavigationBarColor(Color.rgb(13,13,13));
        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(13,13,13));
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(13,13,13));
        root.addView(web, new FrameLayout.LayoutParams(-1,-1));
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, wi) -> {
                android.graphics.Insets p = wi.getInsets(WindowInsets.Type.systemBars() |
                    WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(p.left,p.top,p.right,p.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        setContentView(root);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest req) {
                return true; // Only explicit, user-confirmed share links leave the local player.
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView w, WebResourceRequest req) {
                if (base != null && req.getUrl().toString().startsWith(base)) return null;
                return new WebResourceResponse("text/plain","utf-8",403,"Forbidden",
                    Collections.emptyMap(),new java.io.ByteArrayInputStream(new byte[0]));
            }
            @Override public void onReceivedError(WebView w, WebResourceRequest req, WebResourceError error) {
                if (req.isForMainFrame()) showError("房间连接失败，请重新打开应用。");
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (chooser != null) chooser.onReceiveValue(null);
                chooser = callback;
                Intent files = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*");
                files.addCategory(Intent.CATEGORY_OPENABLE);
                files.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
                try { startActivityForResult(files, FILES); }
                catch (ActivityNotFoundException e) { chooser.onReceiveValue(null); chooser = null; }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(),"SyncWaveNative");
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
        }
        captureShare(getIntent());
        Intent intent = new Intent(this,RoomService.class);
        startForegroundService(intent);
        bound = bindService(intent,connection,BIND_AUTO_CREATE);
        updates = new Updates(new java.io.File(getCacheDir(),"updates"),true);
        main.postDelayed(periodicUpdate,3000);
    }

    private void loadWhenReady() {
        if (service == null || isFinishing() || isDestroyed()) return;
        if (service.failed) { showError("无法启动局域网房间，请检查网络和存储空间。"); return; }
        if (service.server == null) { main.postDelayed(this::loadWhenReady,75); return; }
        String url = service.server.url();
        base = url.substring(0,url.indexOf('#'));
        web.loadUrl(url);
        submitShare();
    }

    private void showError(String message) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            new AlertDialog.Builder(this).setTitle("SyncWave").setMessage(message)
                .setPositiveButton("重新加载",(d,i) -> loadWhenReady())
                .setNegativeButton("关闭",(d,i) -> end()).show();
        });
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        captureShare(intent);
        submitShare();
    }

    private void captureShare(Intent intent) {
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (SharedLink.parse(text) != null) pendingShare = text;
            else toast("请分享网易云、QQ 音乐或汽水音乐的歌曲链接");
        }
    }

    private void submitShare() {
        if (pendingShare != null && service != null && service.server != null) {
            service.server.share(pendingShare);
            pendingShare = null;
        }
    }

    private final class Bridge {
        @JavascriptInterface public void updateSettings() {
            runOnUiThread(MainActivity.this::updateDialog);
        }
        @JavascriptInterface public String deviceName() {
            String model = Build.MODEL;
            if (model.matches("(?i)PJZ110|CPH2649|CPH2653|CPH2655")) return "一加 13";
            return model.length() > 28 ? model.substring(0,28) : model;
        }
        @JavascriptInterface public void requestLive(boolean link, boolean keys) {
            runOnUiThread(() -> explainCapture(link,keys));
        }
        @JavascriptInterface public void stopLive() {
            runOnUiThread(() -> { if (service != null) service.stopSharing(); });
        }
        @JavascriptInterface public void endRoom() { runOnUiThread(MainActivity.this::end); }
        @JavascriptInterface public void calibrate() {
            runOnUiThread(() -> {
                if (asking || service == null || service.sharing() || check != null) return;
                new AlertDialog.Builder(MainActivity.this).setTitle("用麦克风校准多台扬声器？")
                    .setMessage("请靠近放置参与外放的设备，保持安静。音乐将暂停，设备会依次发出三组短音。"
                        + "每台校准约需 4 秒，录音仅在本机内存中分析，不保存、不传输。")
                    .setNegativeButton("取消",null)
                    .setPositiveButton("开始校准",(d,i) -> {
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startCheck();
                        else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, CALIBRATE_PERMISSION);
                    }).show();
            });
        }
        @JavascriptInterface public void openNativeReceiver() {
            runOnUiThread(MainActivity.this::showReceiverDialog);
        }
        @JavascriptInterface public void openSong(String url) {
            SharedLink song = SharedLink.parse(url);
            if (song == null || !song.url.equals(url)) return;
            runOnUiThread(() -> {
                Intent intent = new Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
                String app = song.provider.equals("网易云音乐") ? "com.netease.cloudmusic" :
                    song.provider.equals("QQ 音乐") ? "com.tencent.qqmusic" : "com.luna.music";
                try { startActivity(new Intent(intent).setPackage(app)); }
                catch (ActivityNotFoundException | SecurityException e) {
                    try { startActivity(intent); }
                    catch (Exception ignored) { toast("没有可打开此链接的应用"); }
                }
            });
        }
    }

    private void explainCapture(boolean linked, boolean keys) {
        if (service == null || asking || service.sharing() || check != null) return;
        String message = "仅把本机允许采集的媒体和游戏声音传给已配对的设备。系统会请求录音和屏幕共享权限，"
            + "SyncWave 不读取麦克风或屏幕画面。请在系统窗口选择整个屏幕，然后打开音乐 App 播放。可随时在通知栏或音源面板停止。";
        if (linked) message += "\n\n已选择联动系统媒体音量，同房间的设备将能调节这台手机的媒体音量。";
        if (keys) message += "\n\n已选择允许房间遥控本机当前音乐 App 的播放、暂停和切歌。";
        new AlertDialog.Builder(this).setTitle("允许实时转播？").setMessage(message)
            .setPositiveButton("继续",(dialog,which) -> {
                asking = true;
                linkVolume = linked;
                linkKeys = keys;
                List<String> ask = new ArrayList<>();
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                    ask.add(Manifest.permission.RECORD_AUDIO);
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    ask.add(Manifest.permission.POST_NOTIFICATIONS);
                if (ask.isEmpty()) projectionDialog();
                else requestPermissions(ask.toArray(new String[0]), MIC_PERMISSION);
            }).setNegativeButton("取消",null).show();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request,permissions,grants);
        if (request == CALIBRATE_PERMISSION) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startCheck();
            else toast("未开启麦克风，仍可手动调校");
            return;
        }
        if (request != MIC_PERMISSION) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) projectionDialog();
        else { asking = false; toast("未授权采集音频，仍可继续使用同步播放"); }
    }

    private void projectionDialog() {
        try {
            MediaProjectionManager pm = getSystemService(MediaProjectionManager.class);
            Intent capture = Build.VERSION.SDK_INT >= 34
                ? pm.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
                : pm.createScreenCaptureIntent();
            startActivityForResult(capture,CAPTURE);
        } catch (RuntimeException e) { asking = false; toast("系统无法开启媒体共享"); }
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request == INSTALL_PERMISSION) {
            if (getPackageManager().canRequestPackageInstalls()) installUpdate();
            else toast("未获得安装权限，可稍后从使用帮助重试");
        } else if (request == CAPTURE) {
            asking = false;
            if (result == RESULT_OK && data != null && service != null) service.startSharing(result,data,linkVolume,linkKeys);
            else toast("已取消实时转播");
        } else if (request == FILES && chooser != null) {
            List<Uri> selected = new ArrayList<>();
            if (result == RESULT_OK && data != null) {
                ClipData clip = data.getClipData();
                if (clip != null) for (int i=0; i<clip.getItemCount() && i<40; i++) selected.add(clip.getItemAt(i).getUri());
                else if (data.getData() != null) selected.add(data.getData());
            }
            selected.removeIf(u -> u == null || !"content".equals(u.getScheme()));
            chooser.onReceiveValue(selected.isEmpty() ? null : selected.toArray(new Uri[0]));
            chooser = null;
        }
    }

    private void back() {
        web.evaluateJavascript("window.onSyncWaveBack && window.onSyncWaveBack()",result -> {
            if (!"true".equals(result)) moveTaskToBack(true);
        });
    }
    private void startCheck() {
        if (service == null || service.server == null || service.sharing() || check != null || isFinishing()) return;
        check = new SpeakerCheck(service.server, () -> main.post(() -> check = null));
        new Thread(check,"sw-speaker-check").start();
    }
    private boolean autoUpdate() { return getPreferences(MODE_PRIVATE).getBoolean("autoUpdate",true); }

    private void checkUpdates(boolean manual) {
        if (manual) toast("正在检查更新…");
        updates.check(msg -> {},()->runOnUiThread(()->{
            if (isFinishing() || isDestroyed() || (!manual && !autoUpdate())) return;
            if (updates.ready()!=null) {
                if (resumed) updateDialog();
                else pendingUpdate=true;
            } else if (manual) toast(updates.status);
        }));
    }

    private void updateDialog() {
        Updates.Package pkg=updates.ready();
        boolean ready=pkg!=null;
        CheckBox auto = new CheckBox(this);
        auto.setText("自动检查并下载更新");
        auto.setChecked(autoUpdate());
        auto.setOnCheckedChangeListener((v,enabled)->getPreferences(MODE_PRIVATE).edit()
            .putBoolean("autoUpdate",enabled).apply());
        new AlertDialog.Builder(this).setTitle("SyncWave "+Updates.VERSION)
            .setMessage(ready ? "新版 "+pkg.version+" 已校验。更新会中断房间，建议播放结束后安装。" :
                updates.status+"\n通过 GitHub 检查正式版，安装前需系统确认。")
            .setView(auto).setNegativeButton("稍后",null)
            .setPositiveButton(ready?"安装更新":"检查更新",(d,i)->{
                if (ready) installUpdate(); else checkUpdates(true);
            }).show();
    }

    private void installUpdate() {
        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:"+getPackageName())),INSTALL_PERMISSION);
                return;
            }
            Updates.Package pkg=updates.ready();
            if (pkg==null || !pkg.valid()) { toast("更新包已失效，正在重新检查"); checkUpdates(true); return; }
            android.content.pm.PackageInfo next=getPackageManager().getPackageArchiveInfo(
                pkg.file.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
            android.content.pm.PackageInfo current=getPackageManager().getPackageInfo(getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
            if (next==null || !getPackageName().equals(next.packageName) || !pkg.version.equals(next.versionName)
                || next.getLongVersionCode()<=current.getLongVersionCode() || next.signingInfo==null
                || !Arrays.equals(next.signingInfo.getApkContentsSigners(),current.signingInfo.getApkContentsSigners())) {
                toast("安装包版本或签名不匹配，已停止安装"); return;
            }
            Uri uri=UpdateProvider.uri(pkg.file);
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri,UpdateProvider.MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) { toast("无法启动系统安装程序，请检查权限"); }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed=true;
        if (pendingUpdate) { pendingUpdate=false; updateDialog(); }
    }
    @Override protected void onPause() {
        resumed=false;
        if (check != null) check.cancel();
        super.onPause();
    }
    @Override public void onBackPressed() { back(); }
    private void end() {
        if (service != null) service.end();
        else stopService(new Intent(this,RoomService.class));
        finishAndRemoveTask();
    }
    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView receiverLabel(String text, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(14);
        v.setTextColor(color);
        v.setPadding(0,dp(14),0,dp(7));
        return v;
    }

    private EditText receiverField(String hint) {
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setTextSize(16);
        input.setTextColor(0xfffafafa);
        input.setHintTextColor(0xffa3a3a3);
        input.setHint(hint);
        input.setPadding(dp(14),dp(13),dp(14),dp(13));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(6));
        bg.setColor(0xff101010);
        bg.setStroke(dp(1),0xff383838);
        input.setBackground(bg);
        return input;
    }

    private void showReceiverDialog() {
        if (service == null) return;
        SharedPreferences prefs = getSharedPreferences("sw_rx", MODE_PRIVATE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24),0,dp(24),dp(10));
        boolean running = service.receiving();
        box.addView(receiverLabel(running ? "●  正在接收房间音频" : "●  尚未连接 · UDP 接收", running ? 0xff77dfb7 : 0xffcccccc));
        TextView addressLabel = receiverLabel("建房地址或邀请链接",0xfffafafa);
        EditText addr = receiverField("例如 192.168.1.8:8765");
        addr.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        addr.setText(prefs.getString("host", ""));
        addr.setId(View.generateViewId());
        addressLabel.setLabelFor(addr.getId());
        TextView pinLabel = receiverLabel("房间码",0xfffafafa);
        EditText pin = receiverField("输入六位数字");
        pin.setId(View.generateViewId());
        pinLabel.setLabelFor(pin.getId());
        pin.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        pin.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(6)});
        pin.setLetterSpacing(.12f);
        box.addView(addressLabel); box.addView(addr); box.addView(pinLabel); box.addView(pin);
        box.addView(receiverLabel("连接同一个 Wi-Fi。使用完整邀请链接时，无需输入房间码。",0xffb5b5b5));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("加入其他房间").setView(scroll)
            .setNeutralButton(running ? "停止接收" : null, (d, w) -> {
                if (service != null) service.stopNativeReceiver();
                toast("已停止原生接收");
            })
            .setNegativeButton("取消", null)
            .setPositiveButton(running ? "重新连接" : "加入房间",null).create();
        dialog.show();
        addr.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void afterTextChanged(android.text.Editable s) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {
                int visibility = s.toString().matches(".*#(?:key=)?[a-zA-Z0-9_-]{8,}.*") ? View.GONE : View.VISIBLE;
                pin.setVisibility(visibility);
                pinLabel.setVisibility(visibility);
            }
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String raw = addr.getText().toString().trim();
            if (raw.isEmpty()) { addr.setError("请填写建房地址"); addr.requestFocus(); return; }
            if (pin.getVisibility() == View.VISIBLE && !pin.getText().toString().matches("[0-9]{6}")) {
                pin.setError("请输入六位房间码"); pin.requestFocus(); return;
            }
            connectNative(prefs,raw,pin.getText().toString());
            dialog.dismiss();
        });
    }

    private void connectNative(SharedPreferences prefs, String raw, String pinVal) {
        if (raw.isEmpty() || service == null) { toast("请输入房主地址"); return; }
        String host = raw.replaceFirst("^https?://", "");
        String key = null;
        int hash = host.indexOf('#');
        if (hash >= 0) { key = host.substring(hash + 1).replaceFirst("^key=", ""); host = host.substring(0, hash); }
        host = host.replaceAll("/.*$", "");
        int port = 8765;
        int colon = host.lastIndexOf(':');
        if (colon > 0) {
            try { port = Integer.parseInt(host.substring(colon + 1)); host = host.substring(0, colon); }
            catch (Exception e) { toast("端口格式无效"); return; }
        }
        if (host.isEmpty() || port < 1 || port > 65535) { toast("房主地址或端口无效"); return; }
        prefs.edit().putString("host", host + ":" + port).remove("pin").apply();
        double offset = prefs.getFloat("offset", 0f);
        String name = new Bridge().deviceName() + " (UDP)";
        Context app = getApplicationContext();
        Handler uiHandler = new Handler(Looper.getMainLooper());
        try {
            service.startNativeReceiver(host, port, key != null && !key.isEmpty() ? key : pinVal,
                key == null || key.isEmpty(), name, offset, new UdpReceiverSession.Listener() {
                    @Override public void onState(String s, boolean c, double rtt, double drift, double delay) {}
                    @Override public void onCalibrated(int delayMs) {
                        prefs.edit().putFloat("offset", delayMs).apply();
                        uiHandler.post(() -> Toast.makeText(app, "原生接收端声学校准完成：" + delayMs + " ms", Toast.LENGTH_LONG).show());
                    }
                    @Override public void onError(String msg) {
                        uiHandler.post(() -> Toast.makeText(app, msg, Toast.LENGTH_LONG).show());
                    }
                });
            toast("已启动原生低延迟 UDP 接收（支持息屏同步）");
        } catch (RuntimeException e) {
            toast(e.getMessage() != null ? e.getMessage() : "原生接收启动失败");
        }
    }

    private void toast(String message) { Toast.makeText(this,message,Toast.LENGTH_LONG).show(); }
    @Override protected void onDestroy() {
        if (updates!=null) updates.close();
        main.removeCallbacksAndMessages(null);
        if (chooser != null) chooser.onReceiveValue(null);
        if (service != null) service.onEnd = null;
        if (bound) unbindService(connection);
        if (web != null) {
            web.removeJavascriptInterface("SyncWaveNative");
            web.destroy();
        }
        super.onDestroy();
    }
}
