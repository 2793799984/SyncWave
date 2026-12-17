package syncwave;

import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONObject;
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
        SodaAccount s = new SodaAccount(mock);
        JSONObject qr = s.login();
        assert qr.length()==1 && qr.has("image");
        for (int code : new int[]{801,802,802,803}) assert s.check().getInt("status")==code;
        assert s.connected();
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
        System.out.println("PASS Soda login, saved and created playlists, expiry, rejection and preview selection");
    }
}
