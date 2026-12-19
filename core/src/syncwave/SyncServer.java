package syncwave;

import org.json.JSONObject;
import org.json.JSONArray;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

import static syncwave.Util.*;
import static syncwave.Http.*;

/** A self-contained, single-room HTTP + WebSocket server for trusted private Wi-Fi. */
public final class SyncServer implements Closeable, Room.Hooks {
    public interface Platform {
        boolean android();
        InputStream asset(String path) throws IOException;
        default void multicast(boolean enabled) {}
        default void volume(int percent) {}
        default boolean mediaAllowed() { return false; }
        default void mediaButton(String action) {}
        default MusicStore musicStore() { return null; }
        default File installer() { return null; }
    }

    private final Platform platform;
    private final File folder;
    private final String key = token(18), ownerKey = token(24);
    private final String apk = "/install/" + token(16) + "/SyncWave-Android.apk";
    private final String pin = String.format(Locale.ROOT, "%06d", RNG.nextInt(1000000));
    private final ServerSocket listener = new ServerSocket();
    private final Set<Socket> sockets = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(0, 38, 30, TimeUnit.SECONDS,
            new SynchronousQueue<>(), threads("sw-net"));
    private final ScheduledExecutorService timer = Executors.newScheduledThreadPool(2, threads("sw-clock"));
    private final Semaphore uploads = new Semaphore(3);
    private final Room room = new Room(this);
    private volatile BiConsumer<Room, Room.Peer> calibration;
    private final MediaFetch fetch;
    private final MusicLibrary library;
    private final Dlna dlna;
    private final UdpSync udp;
    private final boolean local;
    private final AtomicInteger sequence = new AtomicInteger();
    private volatile boolean stopped;
    private volatile List<Inet4Address> addresses = Collections.emptyList();
    private double lastAttempt;
    private int failures;

    public SyncServer(Platform platform, File cacheDir, int port, boolean localOnly) throws IOException {
        this.platform = platform;
        this.local = localOnly;
        folder = new File(cacheDir, "room-" + token(10));
        if (!folder.mkdirs()) throw new IOException("无法创建临时音乐目录");
        fetch = new MediaFetch(folder, room);
        library = new MusicLibrary(fetch,room,platform.musicStore());
        dlna = new Dlna(room, fetch, this, platform);
        UdpSync udpTemp = null;
        try {
            InetAddress bind = InetAddress.getByName(local ? "127.0.0.1" : "0.0.0.0");
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(bind, port), 40);
            udpTemp = new UdpSync(room, key, ownerKey, local, listener.getLocalPort());
            this.udp = udpTemp;
            updateAddresses();
            timer.scheduleAtFixedRate(room::tick, 40, 40, TimeUnit.MILLISECONDS);
            timer.scheduleWithFixedDelay(this::updateAddresses, 4, 4, TimeUnit.SECONDS);
            threads("sw-accept").newThread(this::accept).start();
        } catch (IOException e) {
            Util.close(udpTemp);
            close();
            throw e;
        }
    }

    public int port() { return listener.getLocalPort(); }
    public int udpPort() { return udp != null ? udp.port() : 0; }
    public String url() { return "http://127.0.0.1:" + port() + "/#" + ownerKey; }
    public String pin() { return pin; }
    public List<String> urls() {
        List<String> result = new ArrayList<>();
        for (Inet4Address addr : addresses) result.add("http://" + addr.getHostAddress() + ":" + port() + "/");
        return result;
    }
    List<Inet4Address> addresses() { return addresses; }
    public boolean android() { return platform.android(); }
    public boolean casting() { return dlna.enabled(); }
    public void sourceVolume(int percent) { platform.volume(percent); }
    public boolean mediaAllowed() { return platform.mediaAllowed(); }
    public void mediaButton(String action) { platform.mediaButton(action); }
    @Override public double udpLiveDelayMs() { return udp != null ? udp.requiredDelayMs() : 65.0; }

    public void changeCasting(boolean enabled, Room.Peer owner) {
        timer.execute(() -> {
            try {
                if (!enabled) dlna.stop();
                else if (!stopped) dlna.start();
            } catch (IOException e) { Room.error(owner, e.getMessage()); }
            room.broadcast();
        });
    }

    private void updateAddresses() {
        if (local) return;
        List<Inet4Address> fresh = interfaces();
        if (fresh.equals(addresses)) return;
        addresses = Collections.unmodifiableList(fresh);
        if (casting()) dlna.stop();
        room.network(new JSONArray(urls()));
    }

    public void live(boolean enabled, boolean link, int volume) { room.live(enabled, link, volume); }
    public void liveStatus(String status) { room.liveStatus(status); }
    public void sourceChanged(int percent) { room.sourceChanged(percent); }
    public void notice(String message) { room.notice(message); }
    public void defaultAdmin(boolean enabled) { room.defaultAdmin(enabled); }
    void onCalibration(BiConsumer<Room, Room.Peer> handler) { calibration = handler; }
    @Override public void requestCalibration(Room.Peer owner) {
        if (calibration != null) calibration.accept(room, owner);
        else Room.Hooks.super.requestCalibration(owner);
    }
    public String beginProbe() { return room.beginProbe(); }
    public String nextProbe() { return room.nextProbe(); }
    public void finishProbe(String id, Integer remoteDelay) { room.finishProbe(id, remoteDelay); }

    /** PCM 16-bit stereo, 48 kHz. Header: sequence, sample rate, capture time (all little endian). */
    public void audio(byte[] samples, int count) {
        if (count <= 0 || count % 4 != 0 || count > samples.length) return;
        double captureStart = now() - count / 192.0;
        double liveDelay = room.liveDelayMs();
        if (udp != null) udp.broadcastAudio(samples, count, captureStart, liveDelay);
        ByteBuffer packet = ByteBuffer.allocate(16 + count).order(ByteOrder.LITTLE_ENDIAN);
        packet.putInt(sequence.getAndIncrement()).putInt(48000).putDouble(captureStart);
        packet.put(samples, 0, count);
        room.pcm(packet.array());
    }

    public void share(String text) {
        SharedLink link = SharedLink.parse(text);
        if (link != null) room.share(link);
    }

    private void accept() {
        while (!stopped) {
            try {
                Socket s = listener.accept();
                if (!lan(s.getInetAddress()) || !lan(s.getLocalAddress()) || stopped) { Util.close(s); continue; }
                sockets.add(s);
                try { pool.execute(() -> serve(s)); }
                catch (RejectedExecutionException e) { sockets.remove(s); Util.close(s); }
            } catch (IOException e) { if (!stopped) Util.close(this); }
        }
    }

    private void serve(Socket s) {
        try {
            s.setTcpNoDelay(true);
            s.setSoTimeout(16000);
            InputStream in = new BufferedInputStream(s.getInputStream(), 16384);
            OutputStream out = new BufferedOutputStream(s.getOutputStream(), 8192);
            boolean websocket = false;
            try {
                Request req = new Request(in);
                boolean loop = s.getInetAddress().isLoopbackAddress() && s.getLocalAddress().isLoopbackAddress();
                String host = s.getLocalAddress().getHostAddress() + ":" + port();
                if (!host.equals(req.get("host")) && !(loop && ("localhost:" + port()).equals(req.get("host"))))
                    throw new Bad(403, "请用房间显示的地址连接");
                String origin = req.get("origin");
                if (!origin.isEmpty() && !origin.equals("http://" + req.get("host")))
                    throw new Bad(403, "不接受跨站请求");
                if (req.path.equals("/socket")) {
                    if (origin.isEmpty()) throw new Bad(403, "连接来源无效");
                    String[] protocols = req.get("sec-websocket-protocol").split(",\\s*");
                    if (protocols.length != 2 || !protocols[0].equals("sw1")) throw new Bad(403, "请重新配对");
                    boolean owner = loop && same("key." + ownerKey, protocols[1]);
                    if (!owner && !same("key." + key, protocols[1])) throw new Bad(403, "配对已失效");
                    Wire.upgrade(req, out);
                    websocket = true;
                    Wire wire = new Wire(s, room, owner);
                    wire.run(in, out, obj("type", "welcome", "id", wire.id(), "owner", owner, "android", android(),
                        "desktopCalibration", owner && calibration != null,
                        "urls", new JSONArray(urls()), "key", key, "pin", pin, "now", now(), "udpPort", udpPort(),
                        "installer", owner && platform.installer()!=null ? apk.substring(1) : ""));
                } else if (same(apk,req.path) && platform.installer()!=null) {
                    req.require("GET");
                    File installer=platform.installer();
                    try (InputStream stream = new FileInputStream(installer)) {
                        header(out,200,"application/vnd.android.package-archive",installer.length(),
                            "Content-Disposition: attachment; filename=\"SyncWave-Android.apk\"\r\n");
                        copy(stream,out,Track.MAX_SIZE);
                    }
                } else if (req.path.startsWith("/upnp/") && casting()) {
                    dlna.http(req, out, s.getInetAddress(), s.getLocalAddress());
                } else if (req.path.equals("/pair")) {
                    req.require("POST");
                    String ct = req.get("content-type").split(";", 2)[0].trim();
                    if (!ct.equalsIgnoreCase("application/json")) throw new Bad(400, "请求无效");
                    pair(req.body(32).trim());
                    json(out, obj("key", key));
                } else if (req.path.startsWith("/api/")) {
                    String auth = req.get("authorization");
                    if (!same("Bearer " + key, auth) && !(loop && same("Bearer " + ownerKey, auth)))
                        throw new Bad(403, "需要配对");
                    if (req.path.equals("/api/music")) {
                        boolean hostAuth = loop && same("Bearer " + ownerKey, auth);
                        boolean adminAuth = same("Bearer " + key, auth) && room.isAdmin(req.get("x-peer-id"), s.getInetAddress());
                        if (!hostAuth && !adminAuth) throw new Bad(403,"需要房主权限才能访问音乐账号");
                        req.require("POST");
                        json(out,library.run(new JSONObject(req.body(8192))));
                    } else api(req, out);
                } else asset(req, out);
            } catch (Bad e) {
                if (!websocket) text(out, e.code, e.getMessage());
            } catch (Exception e) {
                if (!websocket && !(e instanceof EOFException) && !(e instanceof SocketTimeoutException))
                    text(out, 400, "无法处理请求，请重试");
            }
            out.flush();
        } catch (IOException ignored) {
        } finally {
            sockets.remove(s);
            Util.close(s);
        }
    }

    private synchronized void pair(String value) throws Bad {
        if (now() - lastAttempt > 60000) failures = 0;
        if (failures >= 10) throw new Bad(429, "尝试过多，请稍后重试或扫码加入");
        if (!same(pin, value)) {
            failures++;
            lastAttempt = now();
            throw new Bad(403, "房间码不正确");
        }
        failures = 0;
    }

    private void api(Request req, OutputStream out) throws Exception {
        if (req.path.equals("/api/upload")) {
            req.require("POST");
            if (!uploads.tryAcquire()) throw new Bad(429, "正在接收其他歌曲，请稍后重试");
            File file = null;
            try {
                String name = clean(URLDecoder.decode(req.get("x-track-name", "新歌曲"), "UTF-8"), 120);
                file = File.createTempFile("sw-", ".media", folder);
                req.save(file);
                if (!Track.audio(file)) throw new Bad(415, "不支持此文件，请选择未加密的 MP3、M4A、WAV 或 FLAC");
                Track t = new Track(token(9), name, "本地文件", file, 0, "");
                if (!room.add(t, false)) throw new Bad(413, "队列已满，请移除几首歌曲再试");
                file = null;
                json(out, t.json());
            } finally {
                if (file != null) file.delete();
                uploads.release();
            }
        } else if (req.path.equals("/api/direct")) {
            req.require("POST");
            String uri = req.body(8192).trim();
            if (SharedLink.parse(uri) != null) throw new Bad(400, "音乐分享页请使用「分享点歌」");
            try {
                Track t = fetch.download(uri, "", null);
                if (!room.add(t, false)) throw new Bad(413, "队列已满");
                json(out, t.json());
            } catch (Bad e) { throw e; }
            catch (MediaFetch.Failed e) { throw new Bad(422, e.getMessage()); }
            catch (IOException e) { throw new Bad(422, "获取失败，请检查网络、链接与文件大小"); }
        } else if (req.path.startsWith("/api/track/")) {
            req.require("GET");
            Track t = room.find(req.path.substring(11));
            if (t == null || t.file == null) throw new Bad(404, "找不到这首歌");
            try (InputStream in = new FileInputStream(t.file)) {
                // Fetched into an ArrayBuffer. Attachment disposition triggers a download in some engines.
                header(out, 200, "application/octet-stream", t.size, "");
                copy(in, out, Track.MAX_SIZE);
            }
        } else throw new Bad(404, "无此接口");
    }

    private void asset(Request req, OutputStream out) throws IOException {
        req.require("GET");
        String path = req.path.equals("/") ? "index.html" : req.path.substring(1);
        if (!path.matches("[a-z0-9-]+\\.(html|mjs|js|css|svg|png|woff)")) throw new Bad(404, "无此页面");
        try (InputStream in = platform.asset(path); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            if (in == null) throw new Bad(404, "无此页面");
            copy(in, bytes, 2 * 1024 * 1024);
            String mime = path.endsWith(".html") ? "text/html; charset=utf-8" :
                path.endsWith(".css") ? "text/css; charset=utf-8" : path.endsWith(".svg") ? "image/svg+xml" :
                path.endsWith(".woff") ? "font/woff" : path.endsWith(".png") ? "image/png" : "text/javascript; charset=utf-8";
            answer(out, 200, mime, bytes.toByteArray());
        } catch (FileNotFoundException e) { throw new Bad(404, "无此页面"); }
    }

    @Override public synchronized void close() {
        if (stopped) return;
        stopped = true;
        Util.close(listener);
        Util.close(udp);
        dlna.close();
        fetch.close();
        library.close();
        timer.shutdownNow();
        for (Socket s : sockets) Util.close(s);
        pool.shutdownNow();
        room.close();
        folder.delete();
    }
}

