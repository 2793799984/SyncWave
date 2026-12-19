package syncwave;

import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.net.InetAddress;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import static syncwave.Util.obj;

/** Intercept only within the test client. No port, token file or real account required. */
final class SodaTests {
    static void run() throws Exception {
        int[] polls = {0};
        OkHttpClient mock = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request req = chain.request();
            assert req.url().host().equals("api.qishui.com");
            String path = req.url().encodedPath();
            Response.Builder response = new Response.Builder().code(200).message("OK")
                .protocol(Protocol.HTTP_1_1).request(req);
            JSONObject data;
            if (path.endsWith("/get_qrcode/")) {
                assert req.header("Cookie")==null;
                response.header("Set-Cookie","flow=abc; Secure; Path=/");
                data = obj("data",obj("token","secret","qrcode","data:image/png;base64,AAAA"));
            } else if (path.endsWith("/check_qrconnect/")) {
                assert req.method().equals("POST") && req.header("Cookie").equals("flow=abc");
                String state = new String[]{"new","scanned","confirmed","confirmed","refused"}[polls[0]++];
                if (polls[0]==4) response.header("Set-Cookie","sessionid=fixture; Secure; HttpOnly; Path=/");
                data = obj("data",obj("status",state));
            } else {
                assert req.header("Cookie").contains("sessionid=fixture");
                JSONObject pl = obj("id",7096700219496368135L,"title","收藏","owner","secret");
                if (path.endsWith("/me/playlist")) data = obj("playlists",new JSONArray().put(pl),"has_more",true,"next_cursor",3);
                else if (path.endsWith("/collection/mixed")) data = obj("mixed_collections",new JSONArray().put(obj("track",obj())).put(obj("playlist",pl)));
                else if (path.endsWith("/playlist/detail")) data = obj("media_resources",new JSONArray());
                else data = obj("status_code",1000016);
            }
            return response.body(ResponseBody.create(data.toString(),MediaType.get("application/json"))).build();
        }).build();
        File dir = Files.createTempDirectory("sw-login-test").toFile();
        MusicStore store = File.separatorChar=='/' ? new MusicStore(dir) {
            protected byte[] crypt(byte[] input, boolean encrypt) { return input; }
        } : new WindowsMusicStore(dir);
        SodaAccount s = new SodaAccount(mock);
        s.restore(store);
        JSONObject qr = s.login();
        assert qr.length()==1 && qr.has("image");
        for (int code : new int[]{801,802,802,803}) assert s.check().getInt("status")==code;
        s.disconnect(); // Room closes, only the in-memory copy is cleared.
        s = new SodaAccount(mock);
        s.restore(store);
        assert s.connected();
        cloudRestart(store);
        assert store.load(true).containsKey("sessionid");
        for (boolean saved : new boolean[]{false,true}) {
            JSONObject result = s.lists(saved,"0");
            assert !result.toString().contains("secret");
            assert result.getJSONArray("list").length()==1;
            assert result.getJSONArray("list").getJSONObject(0).getString("id").equals("7096700219496368135");
            assert result.getString("next").equals(saved?"":"3");
        }
        assert s.playlist(obj()).has("media_resources");
        try { s.track("1"); throw new AssertionError(); } catch (Http.Bad e) { assert e.code==401; }
        assert !s.connected();
        assert store.load(true).isEmpty();
        Files.delete(dir.toPath());
        s.login();
        assert s.check().getInt("status")==800;
        s.disconnect();
        assert s.check().getInt("status")==800;
        JSONArray streams = new JSONArray().put(obj("MainPlayUrl","https://example.org/locked","Duration",240,"PlayAuth","locked"));
        assert MusicLibrary.chooseAudio(streams,240000)==null;
        streams.put(obj("MainPlayUrl","https://example.org/sample","Duration",30));
        assert !MusicLibrary.chooseAudio(streams,240000).full;
        streams.put(obj("MainPlayUrl","https://example.org/song","Duration",240.1));
        assert MusicLibrary.chooseAudio(streams,240000).full;
        hardeningChecks();
        System.out.println("PASS Soda login, saved and created playlists, expiry, rejection and preview selection");
    }

    private static void cloudRestart(MusicStore store) throws Exception {
        int[] checks = {0};
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request req = chain.request();
            Response.Builder response = new Response.Builder().code(200).message("OK")
                .protocol(Protocol.HTTP_1_1).request(req);
            String path = req.url().encodedPath();
            JSONObject data;
            if (path.endsWith("/unikey")) data = obj("unikey","abc");
            else if (path.endsWith("/client/login")) {
                if (checks[0]++==0) response.header("Set-Cookie","MUSIC_U=fixture; Path=/; Secure");
                data = obj("code",803);
            } else {
                assert "MUSIC_U=fixture".equals(req.header("Cookie"));
                data = path.endsWith("/get") ? obj("profile",obj("userId","123")) : obj("playlist",new JSONArray());
            }
            return response.body(ResponseBody.create(data.toString(),MediaType.get("application/json"))).build();
        }).build();
        JSONObject login = obj("source","cloud","op","login"), check = obj("source","cloud","op","check");
        JSONObject session = obj("source","cloud","op","session");
        MusicLibrary lib = new MusicLibrary(null,null,store,client);
        lib.run(login);
        assert lib.run(check).getInt("status")==803;
        lib.run(login);
        try { lib.run(check); throw new AssertionError(); } catch (Http.Bad expected) { assert expected.code==422; }
        lib.close();
        lib = new MusicLibrary(null,null,store,client.newBuilder().dispatcher(new Dispatcher()).build());
        assert lib.run(session).getBoolean("connected");
        assert lib.run(obj("source","cloud","op","lists")).getJSONArray("list").length()==0;
        lib.run(obj("source","cloud","op","disconnect"));
        lib.close();
        lib = new MusicLibrary(null,null,store);
        assert !lib.run(session).getBoolean("connected");
        lib.close();
        System.out.println("PASS music login persistence, failed rescan, restored playlist and disconnect");
    }

    private static void hardeningChecks() throws Exception {
        File tmp = Files.createTempDirectory("sw-fetch-test").toFile();
        MediaFetch fetch = new MediaFetch(tmp, null);
        for (int i = 0; i < 4; i++) {
            try { fetch.download("ftp://example.com/a.mp3", "a", null); throw new AssertionError(); }
            catch (MediaFetch.Failed expected) {}
            try { fetch.download("http://127.0.0.1/a.mp3", "a", null); throw new AssertionError(); }
            catch (MediaFetch.Failed expected) {}
        }
        assert fetch.availableSlots() == 2 && fetch.activeCalls() == 0;
        fetch.close();
        assert fetch.client().dispatcher().executorService().isShutdown();
        Updates updates = new Updates(tmp, false);
        updates.close();
        assert updates.client().dispatcher().executorService().isShutdown();
        MusicLibrary lib = new MusicLibrary(fetch, null);
        lib.close();
        assert lib.client().dispatcher().executorService().isShutdown();
        JSONObject sodaData = obj("next_cursor", 10, "has_more", false, "media_resources", new JSONArray()
            .put(obj("entity", obj("track", obj("id", "42", "name", "海风", "singer", "A")))));
        JSONObject parsed = MusicLibrary.sodaTracks(sodaData, "0");
        assert parsed.getJSONArray("list").length() == 1 && parsed.getString("next").isEmpty();
        tmp.delete();
        roomAndResamplerChecks();
    }

    private static final class PeerStub implements Room.Peer, Room.Hooks {
        final boolean owner;
        final String id = Util.token(5);
        int pcmCount;
        PeerStub(boolean owner) { this.owner = owner; }
        public boolean android() { return true; }
        public boolean casting() { return false; }
        public void changeCasting(boolean v, Room.Peer o) {}
        public void sourceVolume(int n) {}
        public String id() { return id; }
        public InetAddress address() { return InetAddress.getLoopbackAddress(); }
        public boolean owner() { return owner; }
        public void send(JSONObject m) {}
        public void pcm(byte[] b) { pcmCount++; }
    }

    private static void roomAndResamplerChecks() {
        PeerStub host = new PeerStub(true), wsPeer = new PeerStub(false), udpPeer = new PeerStub(false);
        Room room = new Room(host);
        for (PeerStub p : new PeerStub[]{host, wsPeer, udpPeer}) {
            assert room.attach(p, obj());
            room.handle(p, obj("type", "hello", "name", p.id, "unlocked", true));
        }
        room.handle(udpPeer, obj("type", "status", "latency", 220.0, "rtt", 40.0, "delay", 0.0, "udp", true, "unlocked", true));
        double highDelay = room.liveDelayMs();
        assert highDelay >= 250.0;
        room.live(true, false, 0);
        room.pcm(new byte[16]);
        assert wsPeer.pcmCount == 1 && udpPeer.pcmCount == 0 : "ws=" + wsPeer.pcmCount + " udp=" + udpPeer.pcmCount;
        room.handle(udpPeer, obj("type", "status", "latency", 10.0, "rtt", 2.0, "delay", 0.0, "udp", true, "unlocked", true));
        double before = room.liveDelayMs();
        for (int i = 0; i < 200; i++) room.liveDelayMs();
        double after = room.liveDelayMs();
        assert after > before - 45.0 && after > 180.0 : "Bounded decay violated: before=" + before + " after=" + after;
        room.close();

        SyncResampler sr = new SyncResampler();
        byte[] pcm = new byte[240 * 4];
        short[] stereo = new short[240 * 2], out = new short[240 * 2];
        sr.pushPcm16(1000.0, 80.0, pcm, 0, 240);
        long idxBefore = sr.maxWrittenIdx();
        sr.pushPcm16(Double.NaN, 80.0, pcm, 0, 240);
        sr.pushShort(Double.POSITIVE_INFINITY, 80.0, stereo, 240);
        sr.pushPcm16(1000.0, Double.NaN, pcm, 0, 240);
        assert sr.hasOrigin() && sr.maxWrittenIdx() == idxBefore;
        sr.pushPcm16(1005.0, 80.0, pcm, 0, 240);
        assert sr.render(out, 240, 1085.0, 1.0f);
        assert Double.isFinite(sr.playDelayMs()) && Double.isFinite(sr.errorMs());
    }
}
