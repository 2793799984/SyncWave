package syncwave;

import okhttp3.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Semaphore;
import static syncwave.Util.*;

/** Only direct public media, or a DLNA controller's own LAN address. Never send cookies or credentials. */
final class MediaFetch implements Closeable {
    static final class Failed extends IOException {
        Failed(String message) { super(message); }
    }
    private final File folder;
    private final Room room;
    private final Semaphore slots = new Semaphore(2);
    private final Set<Call> calls = Collections.synchronizedSet(new HashSet<>());
    private final OkHttpClient baseClient = new OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
        .connectTimeout(7, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS).connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS)).build();
    private volatile boolean closed;

    MediaFetch(File folder, Room room) {
        this.folder = folder;
        this.room = room;
    }

    OkHttpClient client() { return baseClient; }
    int activeCalls() { return calls.size(); }
    int availableSlots() { return slots.availablePermits(); }

    static boolean allowed(InetAddress addr, InetAddress sender) {
        if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress() || addr.isAnyLocalAddress()
            || addr.isLinkLocalAddress() || addr.isMulticastAddress()) return false;
        if (addr.isSiteLocalAddress()) return sender != null && sender.equals(addr);
        byte[] b = addr.getAddress();
        int a = b[0] & 255, c = b[1] & 255, d = b[2] & 255;
        return !(a == 0 || a >= 224 || (a == 100 && c >= 64 && c <= 127)
            || (a == 192 && c == 0) || (a == 192 && c == 88 && d == 99)
            || (a == 198 && (c == 18 || c == 19 || (c == 51 && d == 100)))
            || (a == 203 && c == 0 && d == 113));
    }

    static HttpUrl validate(String uri, InetAddress sender) throws Failed {
        HttpUrl u = HttpUrl.parse(uri);
        if (uri.length() > 8192 || u == null || !u.username().isEmpty() || !u.password().isEmpty()
            || !(u.scheme().equals("http") || u.isHttps())) throw new Failed("只支持 HTTP 或 HTTPS 音频直链");
        boolean local = sender != null && sender.getHostAddress().equals(u.host());
        if (u.port() != 80 && u.port() != 443 && !(local && u.port() >= 1024))
            throw new Failed("不接受这个端口");
        return u;
    }

    Track download(String uri, String name, InetAddress sender) throws IOException {
        return download(uri,name,sender,null);
    }

    Track download(String uri, String name, InetAddress sender, String platform) throws IOException {
        if (closed || !slots.tryAcquire()) throw new Failed("正在接收其他歌曲，请稍后再试");
        File file = null;
        try {
            HttpUrl u = validate(uri, sender);
            // Validate the actual addresses passed to the socket, including every redirect.
            final String allowedHost = sender == null ? "" : sender.getHostAddress();
            OkHttpClient client = baseClient.newBuilder()
                .dns(host -> {
                    List<InetAddress> addresses = new ArrayList<>();
                    for (InetAddress a : InetAddress.getAllByName(host)) {
                        if (allowed(a, allowedHost.equals(host) ? sender : null)) addresses.add(a);
                    }
                    if (addresses.isEmpty()) throw new UnknownHostException("不支持该地址");
                    return addresses;
                })
                .retryOnConnectionFailure(platform!=null).build();
            for (int i = 0; i <= 4; i++) {
                if (closed) throw new Failed("房间已关闭");
                Request request = new Request.Builder().url(u).header("Accept", "audio/*,application/octet-stream;q=0.9")
                    .header("Accept-Encoding", "identity").build();
                Call call = client.newCall(request);
                calls.add(call);
                try {
                    if (closed) throw new Failed("房间已关闭");
                    try (Response response = call.execute()) {
                        if (response.isRedirect()) {
                            String location = response.header("Location");
                            HttpUrl next = location == null ? null : u.resolve(location);
                            if (next == null || (u.isHttps() && !next.isHttps())) throw new Failed("重定向无效");
                            u = validate(next.toString(), sender);
                            continue;
                        }
                        ResponseBody body = response.body();
                        if (!response.isSuccessful() || body == null) throw new Failed("音源未提供可播放的文件");
                        if (body.contentLength() > Track.MAX_SIZE) throw new Failed("单曲最大 64 MB");
                        String mime = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
                        if (mime.contains("html") || mime.startsWith("text/") || mime.contains("json"))
                            throw new Failed("这是普通网页，请使用歌曲分享或可直接播放的音频文件");
                        file = File.createTempFile("sw-", ".media", folder);
                        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
                            copy(body.byteStream(), out, Track.MAX_SIZE);
                        }
                        if (!Track.audio(file)) throw new Failed("没有收到受支持的音频，可能含加密或为流媒体列表");
                        String label = clean(name, 120);
                        if (label.isEmpty()) label = clean(u.pathSegments().get(u.pathSize() - 1), 120);
                        Track track = new Track(token(9), label.isEmpty() ? "网络音频" : label,
                            platform!=null ? platform : sender == null ? "音频直链" : "DLNA 投放", file, 0, sender == null ? "" : uri);
                        file = null;
                        return track;
                    }
                } finally { calls.remove(call); }
            }
            throw new Failed("重定向过多");
        } finally {
            if (file != null) file.delete();
            slots.release();
        }
    }

    @Override public void close() {
        closed = true;
        synchronized (calls) { for (Call call : calls) call.cancel(); }
        baseClient.dispatcher().executorService().shutdown();
        baseClient.connectionPool().evictAll();
    }
}
