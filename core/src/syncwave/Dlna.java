package syncwave;

import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

import static syncwave.UpnpXml.*;
import static syncwave.Util.*;

/** Opt-in subset of UPnP AV. LAN discovery is public; control requires an active, paired peer IP. */
final class Dlna implements Closeable {
    private static final int SSDP_PORT = 1900;
    private static final String MULTICAST = "239.255.255.250";
    private static final String SERVER = "SyncWave/1.0 UPnP/1.0 SyncWave/1.0";
    private static final String XML = "text/xml; charset=\"utf-8\"";
    private final String uuid = "uuid:" + UUID.randomUUID();
    private final Room room;
    private final SyncServer server;
    private final SyncServer.Platform platform;
    private final MediaFetch fetch;
    private final ScheduledExecutorService jobs = Executors.newScheduledThreadPool(3, threads("sw-cast"));
    private final Map<String, Subscription> subscriptions = new ConcurrentHashMap<>();
    private volatile MulticastSocket socket;
    private volatile Inet4Address nic;
    private volatile String pending = "";
    private boolean startWhenReady;
    private int ticket;
    private ScheduledFuture<?> periodic;
    private volatile boolean closed;

    Dlna(Room room, MediaFetch fetch, SyncServer server, SyncServer.Platform platform) {
        this.room = room;
        this.fetch = fetch;
        this.server = server;
        this.platform = platform;
    }

    boolean enabled() { return socket != null && !socket.isClosed(); }

    synchronized void start() throws IOException {
        if (enabled() || closed) return;
        List<Inet4Address> interfaces = server.addresses();
        if (interfaces.isEmpty()) throw new IOException("请先连接同一 Wi-Fi 再开启投放");
        nic = interfaces.get(0);
        MulticastSocket s = new MulticastSocket(null);
        try {
            platform.multicast(true);
            s.setReuseAddress(true);
            s.bind(new InetSocketAddress(SSDP_PORT));
            NetworkInterface network = NetworkInterface.getByInetAddress(nic);
            s.setNetworkInterface(network);
            s.setTimeToLive(1);
            s.joinGroup(new InetSocketAddress(MULTICAST, SSDP_PORT), network);
            socket = s;
            threads("sw-ssdp").newThread(() -> discover(s)).start();
            announce("ssdp:alive");
            periodic = jobs.scheduleAtFixedRate(() -> { if (enabled()) announce("ssdp:alive"); }, 55, 55, TimeUnit.SECONDS);
            room.notice("已开启 DLNA · 在兼容的音乐 App 中选择 SyncWave");
        } catch (Exception e) {
            s.close();
            socket = null;
            platform.multicast(false);
            throw new IOException("投放服务启动失败，请检查 Wi-Fi 和 UDP 1900 端口");
        }
    }

    synchronized void stop() {
        ticket++;
        pending = "";
        startWhenReady = false;
        if (periodic != null) periodic.cancel(false);
        subscriptions.clear();
        if (socket != null) {
            announce("ssdp:byebye");
            socket.close();
            socket = null;
            platform.multicast(false);
        }
    }

    @Override public synchronized void close() {
        closed = true;
        stop();
        jobs.shutdownNow();
    }

    private String location() { return "http://" + nic.getHostAddress() + ":" + server.port() + "/upnp/device.xml"; }

    private List<String> targets() {
        return Arrays.asList("upnp:rootdevice", uuid, DEVICE, urn(SERVICES[0]), urn(SERVICES[1]), urn(SERVICES[2]));
    }

    private String usn(String target) { return uuid + (target.equals(uuid) ? "" : "::" + target); }

    private void announce(String type) {
        try {
            for (String target : targets()) {
                send("NOTIFY * HTTP/1.1\r\nHOST: " + MULTICAST + ":1900\r\nNT: " + target + "\r\nNTS: "
                    + type + "\r\nUSN: " + usn(target) + "\r\n", InetAddress.getByName(MULTICAST), SSDP_PORT);
            }
        } catch (Exception ignored) {}
    }

    private void send(String head, InetAddress to, int port) throws IOException {
        MulticastSocket active = socket;
        if (active == null) return;
        byte[] data = utf8(head + "CACHE-CONTROL: max-age=120\r\nLOCATION: " + location()
                + "\r\nSERVER: " + SERVER + "\r\n\r\n");
        active.send(new DatagramPacket(data, data.length, to, port));
    }

    private void discover(MulticastSocket s) {
        Pattern targetHeader = Pattern.compile("(?im)^ST:\\s*([^\\r\\n]+)");
        int count = 0;
        double window = now();
        while (s == socket && !s.isClosed()) {
            try {
                DatagramPacket msg = new DatagramPacket(new byte[4096], 4096);
                s.receive(msg);
                if (!lan(msg.getAddress()) || msg.getPort() < 1024) continue;
                if (now() - window >= 1000) { count = 0; window = now(); }
                String request = new String(msg.getData(), 0, msg.getLength(), StandardCharsets.US_ASCII);
                if (!request.startsWith("M-SEARCH *") || !request.contains("ssdp:discover") || ++count > 32) continue;
                Matcher matcher = targetHeader.matcher(request);
                if (!matcher.find()) continue;
                String st = matcher.group(1).trim();
                for (String t : targets()) if (st.equalsIgnoreCase("ssdp:all") || t.equalsIgnoreCase(st)) {
                    send("HTTP/1.1 200 OK\r\nEXT:\r\nST: " + t + "\r\nUSN: " + usn(t) + "\r\n",
                        msg.getAddress(), msg.getPort());
                }
            } catch (IOException ignored) { if (s.isClosed()) break; }
        }
    }

    void http(Http.Request request, OutputStream out, InetAddress remote, InetAddress local) throws IOException {
        String path = request.path;
        if (path.equals("/upnp/device.xml")) {
            request.require("GET");
            Http.answer(out, 200, XML, utf8(device(uuid)));
            return;
        }
        String[] parts = path.split("/");
        if (parts.length != 4 || !Arrays.asList(SERVICES).contains(parts[2])) throw new Http.Bad(404, "未知服务");
        String service = parts[2];
        if (parts[3].equals("service.xml")) {
            request.require("GET");
            Http.answer(out, 200, XML, utf8(scpd(service)));
            return;
        }
        if (!room.paired(remote)) throw new Http.Bad(403, "请先扫码加入房间");
        if (parts[3].equals("events")) { subscribe(request, out, service, remote); return; }
        if (!parts[3].equals("control")) throw new Http.Bad(404, "未知服务");
        request.require("POST");
        String sa = request.get("soapaction").replace("\"", "").trim();
        String prefix = urn(service) + "#";
        if (!sa.startsWith(prefix) || !actionAllowed(service, sa.substring(prefix.length()))) {
            Http.answer(out, 500, XML, utf8(fault(401, "Invalid Action")));
            return;
        }
        String act = sa.substring(prefix.length());
        String body = request.body(65536);
        try {
            String response = execute(act, body, remote);
            Http.answer(out, 200, XML, utf8(soap(service, act, response)));
        } catch (IllegalArgumentException | MediaFetch.Failed e) {
            Http.answer(out, 500, XML, utf8(fault(402, "Invalid Args")));
        }
    }

    private synchronized void load(String uri, String name, InetAddress sender) throws MediaFetch.Failed {
        if (!enabled() || room.live()) throw new IllegalArgumentException();
        MediaFetch.validate(uri, sender);
        int generation = ++ticket;
        pending = uri;
        startWhenReady = false;
        room.transport("Pause", 0);
        room.notice("正在接收投放音频…");
        jobs.execute(() -> {
            try {
                Track t = fetch.download(uri, name, sender);
                synchronized (this) {
                    if (ticket != generation || !enabled() || room.live()) { t.dispose(); return; }
                    pending = "";
                    if (!room.add(t, startWhenReady)) room.notice("投放失败，请先清理队列");
                    else if (!startWhenReady) room.cue(t);
                }
            } catch (IOException e) {
                synchronized (this) {
                    if (ticket != generation) return;
                    pending = "";
                    room.notice("无法接收投放，需可读取的非加密音频文件");
                }
            }
        });
    }

    private synchronized String execute(String act, String body, InetAddress sender) throws MediaFetch.Failed {
        if (!enabled()) throw new IllegalArgumentException();
        JSONObject state = room.snapshot();
        String uri = pending.isEmpty() ? room.uri() : pending;
        String duration = time(state.optJSONObject("track").optDouble("ms"));
        String elapsed = time(room.elapsed());
        switch (act) {
            case "GetProtocolInfo": return tag("Source", "") + tag("Sink", SINK);
            case "GetCurrentConnectionIDs": return tag("ConnectionIDs", "0");
            case "GetCurrentConnectionInfo":
                return tag("RcsID", "0") + tag("AVTransportID", "0") + tag("ProtocolInfo", "http-get:*:audio/mpeg:*")
                    + tag("PeerConnectionManager", "") + tag("PeerConnectionID", "-1") + tag("Direction", "Input") + tag("Status", "OK");
            case "GetVolume": return tag("CurrentVolume", "" + state.optInt("level"));
            case "GetMute": return tag("CurrentMute", state.optBoolean("muted") ? "1" : "0");
            case "ListPresets": return tag("CurrentPresetNameList", "FactoryDefaults");
            case "GetTransportInfo":
                return tag("CurrentTransportState", transportState(state)) + tag("CurrentTransportStatus", "OK") + tag("CurrentSpeed", "1");
            case "GetPositionInfo":
                return tag("Track", "1") + tag("TrackDuration", duration) + tag("TrackMetaData", "")
                    + tag("TrackURI", uri) + tag("RelTime", elapsed) + tag("AbsTime", elapsed)
                    + tag("RelCount", "2147483647") + tag("AbsCount", "2147483647");
            case "GetMediaInfo":
                return tag("NrTracks", "1") + tag("MediaDuration", duration) + tag("CurrentURI", uri)
                    + tag("CurrentURIMetaData", "") + tag("NextURI", "") + tag("NextURIMetaData", "")
                    + tag("PlayMedium", "NETWORK") + tag("RecordMedium", "NOT_IMPLEMENTED") + tag("WriteStatus", "NOT_IMPLEMENTED");
            case "GetCurrentTransportActions": return tag("Actions", "Play,Pause,Stop,Seek,Next,Previous");
            case "GetTransportSettings": return tag("PlayMode", "NORMAL") + tag("RecQualityMode", "NOT_IMPLEMENTED");
            case "GetDeviceCapabilities": return tag("PlayMedia", "NETWORK") + tag("RecMedia", "NOT_IMPLEMENTED") + tag("RecQualityModes", "NOT_IMPLEMENTED");
            case "SetAVTransportURI":
                String address = field(body, "CurrentURI");
                if (address.isEmpty()) { pending = ""; ticket++; room.transport("Stop", 0); }
                else load(address, field(field(body, "CurrentURIMetaData"), "title"), sender);
                break;
            case "SetVolume": if (!room.live()) room.transport(act, Integer.parseInt(field(body, "DesiredVolume"))); break;
            case "SetMute": if (!room.live()) room.transport(act, field(body, "DesiredMute").matches("(?i)1|true") ? 1 : 0); break;
            case "Seek": room.transport(act, parseTime(field(body, "Target"))); break;
            case "Stop": ticket++; pending = ""; room.transport(act, 0); break;
            case "Play": case "Pause":
                if (!pending.isEmpty()) startWhenReady = act.equals("Play");
                else room.transport(act, 0);
                break;
            default: room.transport(act, 0);
        }
        return "";
    }

    private String transportState(JSONObject s) {
        if (!pending.isEmpty() || s.optString("mode").equals("loading")) return "TRANSITIONING";
        if (s.optString("mode").equals("playing")) return "PLAYING";
        return s.optDouble("pos") > 0 ? "PAUSED_PLAYBACK" : "STOPPED";
    }

    private final class Subscription implements Runnable {
        final String id = "uuid:" + UUID.randomUUID(), service;
        final InetAddress target;
        final URI callback;
        volatile double expires = now() + 120000;
        int seq;
        String last = "";
        Subscription(String service, InetAddress remote, URI cb) {
            this.service = service;
            target = remote;
            callback = cb;
        }
        public void run() {
            if (!enabled() || now() > expires || !room.paired(target) || !subscriptions.containsKey(id)) {
                subscriptions.remove(id);
                return;
            }
            JSONObject s = room.snapshot();
            String detail;
            if (service.equals("AVTransport"))
                detail = tag("LastChange", "<Event xmlns=\"urn:schemas-upnp-org:metadata-1-0/AVT/\"><InstanceID val=\"0\">"
                    + "<TransportState val=\"" + transportState(s) + "\"/></InstanceID></Event>");
            else if (service.equals("RenderingControl"))
                detail = tag("LastChange", "<Event xmlns=\"urn:schemas-upnp-org:metadata-1-0/RCS/\"><InstanceID val=\"0\">"
                    + "<Volume channel=\"Master\" val=\"" + s.optInt("level") + "\"/><Mute channel=\"Master\" val=\""
                    + (s.optBoolean("muted") ? "1" : "0") + "\"/></InstanceID></Event>");
            else detail = tag("SinkProtocolInfo", SINK);
            if (!detail.equals(last)) {
                try (Socket cb = new Socket()) {
                    cb.connect(new InetSocketAddress(target, callback.getPort()), 800);
                    cb.setSoTimeout(1500);
                    String path = callback.getRawPath().isEmpty() ? "/" : callback.getRawPath();
                    if (callback.getRawQuery() != null) path += "?" + callback.getRawQuery();
                    byte[] payload = utf8(PRE + "<e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\"><e:property>"
                        + detail + "</e:property></e:propertyset>");
                    OutputStream output = cb.getOutputStream();
                    output.write(utf8("NOTIFY " + path + " HTTP/1.1\r\nHOST: " + target.getHostAddress() + ":" + callback.getPort()
                        + "\r\nCONTENT-TYPE: " + XML + "\r\nNT: upnp:event\r\nNTS: upnp:propchange\r\nSID: " + id
                        + "\r\nSEQ: " + seq++ + "\r\nConnection: close\r\nCONTENT-LENGTH: " + payload.length + "\r\n\r\n"));
                    output.write(payload);
                    output.flush();
                    last = detail;
                } catch (IOException e) { subscriptions.remove(id); return; }
            }
            if (!closed) jobs.schedule(this, 1, TimeUnit.SECONDS);
        }
    }

    private synchronized void subscribe(Http.Request req, OutputStream out, String service, InetAddress remote) throws IOException {
        Subscription sub = subscriptions.get(req.get("sid"));
        if (sub != null && (!sub.target.equals(remote) || !sub.service.equals(service))) throw new Http.Bad(412, "Invalid SID");
        if (req.method.equals("UNSUBSCRIBE") && sub != null) {
            subscriptions.remove(sub.id);
            Http.header(out, 200, XML, 0, "");
            return;
        }
        req.require("SUBSCRIBE");
        if (sub == null) {
            if (!req.get("sid").isEmpty() || subscriptions.size() >= 16) throw new Http.Bad(412, "Invalid SID");
            String cb = req.get("callback");
            if (!cb.startsWith("<http://") || !cb.endsWith(">") || cb.length() > 512) throw new Http.Bad(412, "Invalid callback");
            URI uri;
            try { uri = URI.create(cb.substring(1, cb.length() - 1)); }
            catch (IllegalArgumentException e) { throw new Http.Bad(412, "Invalid callback"); }
            if (!remote.getHostAddress().equals(uri.getHost()) || uri.getPort() < 1024 || uri.getPort() > 65535
                || uri.getUserInfo() != null || uri.getFragment() != null) throw new Http.Bad(412, "Invalid callback");
            sub = new Subscription(service, remote, uri);
            subscriptions.put(sub.id, sub);
            jobs.schedule(sub, 180, TimeUnit.MILLISECONDS);
        }
        sub.expires = now() + 120000;
        Http.header(out, 200, XML, 0, "SID: " + sub.id + "\r\nTIMEOUT: Second-120\r\n");
    }
}
