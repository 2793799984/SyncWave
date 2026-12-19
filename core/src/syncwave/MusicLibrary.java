package syncwave;

import okhttp3.*;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.*;
import java.net.Proxy;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;
import static syncwave.Util.*;
import static syncwave.Http.Bad;

/** Host login, room-local QR flows. Never expose provider credentials or signed URLs to peers. */
final class MusicLibrary {
    private static final String CLOUD = "https://music.163.com/api/";
    private static final String CLOUD_QR = "https://interface.music.163.com/api/login/qrcode/";
    private static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static OkHttpClient newClient() { return new OkHttpClient.Builder().followRedirects(false)
        .proxy(Proxy.NO_PROXY).connectTimeout(5,TimeUnit.SECONDS).callTimeout(22, TimeUnit.SECONDS).build(); }
    private final OkHttpClient client;
    private final SodaAccount account;
    private final MusicStore store;
    private boolean cloudLoaded, sodaLoaded;
    private long cloudExpiry;
    private String music = "", cloudKey = "";
    private final MediaFetch fetch;
    private final Room room;

    MusicLibrary(MediaFetch fetch, Room room) { this(fetch,room,null); }

    MusicLibrary(MediaFetch fetch, Room room, MusicStore store) { this(fetch,room,store,newClient()); }

    MusicLibrary(MediaFetch fetch, Room room, MusicStore store, OkHttpClient client) {
        this.fetch = fetch;
        this.room = room;
        this.store = store;
        this.client = client;
        account = new SodaAccount(client);
    }

    private synchronized void restore(boolean soda) {
        if (soda) {
            if (!sodaLoaded && store!=null) account.restore(store);
            sodaLoaded = true;
        } else {
            if (!cloudLoaded && store!=null) {
                Cookie cookie = store.load(false).get("MUSIC_U");
                if (cookie!=null) {
                    music = cookie.value();
                    cloudExpiry = cookie.expiresAt();
                }
            }
            cloudLoaded = true;
            if (cloudExpiry<=System.currentTimeMillis()) music = "";
        }
    }

    private void disconnect(boolean soda) throws Bad {
        if (store!=null) store.save(soda,Collections.emptyList());
        if (soda) account.disconnect(); else music = cloudKey = "";
    }

    OkHttpClient client() { return client; }

    void close() {
        client.dispatcher().cancelAll();
        synchronized (this) {
            account.disconnect();
            music = cloudKey = "";
        }
        client.dispatcher().executorService().shutdown();
        client.connectionPool().evictAll();
    }

    private JSONObject readQr(String path, FormBody form) throws Exception {
        Request req = new Request.Builder().url(CLOUD_QR + path)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", "https://music.163.com/")
            .header("Cookie", "os=pc; appver=3.0.18.203152")
            .post(form).build();
        try (Response r = client.newCall(req).execute()) {
            if (!r.isSuccessful() || r.body()==null)
                throw new Bad(422,"平台暂未提供数据");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            copy(r.body().byteStream(),bytes,12*1024*1024);
            JSONObject data = new JSONObject(bytes.toString("UTF-8"));
            if (path.startsWith("client/login") && data.optInt("code")==803) {
                cloudKey = "";
                for (Cookie cookie : Cookie.parseAll(req.url(),r.headers())) {
                    if (!cookie.name().equals("MUSIC_U") || cookie.value().isEmpty()
                        || cookie.expiresAt()<=System.currentTimeMillis()) continue;
                    if (store!=null) store.save(false,Collections.singleton(cookie));
                    music = cookie.value();
                    cloudExpiry = cookie.expiresAt();
                    return data;
                }
                throw new Bad(422,"已确认但未收到网易云登录凭据，请重新扫码");
            }
            return data;
        } catch (Bad error) { throw error; }
        catch (IOException ex) {
            throw new Bad(422,"连接音乐平台失败，请检查网络");
        }
    }

    private JSONObject read(String url) throws Exception {
        return read(url,null);
    }

    private JSONObject read(String url, JSONObject payload) throws Exception {
        Request.Builder b = new Request.Builder().url(url).header("User-Agent","Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36");
        if (url.startsWith(CLOUD)) {
            b.header("Referer","https://music.163.com/");
            if (!music.isEmpty()) b.header("Cookie","MUSIC_U=" + music);
        }
        if (payload!=null) b.post(RequestBody.create(payload.toString(),MediaType.get("application/json")));
        try (Response r = client.newCall(b.build()).execute()) {
            if (!r.isSuccessful() || r.body()==null)
                throw new Bad(422,"平台暂未提供数据");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            copy(r.body().byteStream(),bytes,12*1024*1024);
            JSONObject data = new JSONObject(bytes.toString("UTF-8"));
            return data;
        } catch (Bad error) { throw error; }
        catch (IOException ex) {
            throw new Bad(422,"连接音乐平台失败，请检查网络");
        }
    }

    static String number(String id) throws Bad {
        if (!id.matches("[0-9]{1,30}")) throw new Bad(400,"歌曲或歌单编号无效");
        return id;
    }

    JSONObject run(JSONObject p) throws Exception {
        String op = p.optString("op"), id = p.optString("id"), source = p.optString("source");
        if (op.equals("resolve")) return resolve(p.optString("text"));
        boolean soda = source.equals("soda");
        if (!soda && !source.equals("cloud")) throw new Bad(400,"未知平台");
        restore(soda);
        if (op.equals("play") || op.equals("enqueue"))
            return play(soda,number(id),clean(p.optString("name"),110),op.equals("play"));
        return runLocked(op,id,soda,p);
    }

    private synchronized JSONObject runLocked(String op, String id, boolean soda, JSONObject p) throws Exception {
        if (op.equals("session")) return obj("connected",soda ? account.connected() : !music.isEmpty());
        if (op.equals("disconnect")) {
            disconnect(soda);
            return obj();
        }
        if (soda && op.equals("saved")) return account.lists(true,p.optString("cursor","0"));
        if (op.equals("login")) {
            if (soda) return account.login();
            cloudKey = readQr("unikey?t="+System.currentTimeMillis(),
                new FormBody.Builder().add("type","3").build()).getString("unikey");
            return obj("qr","https://music.163.com/login?codekey="+cloudKey);
        }
        if (op.equals("check")) {
            if (soda) return account.check();
            String key = cloudKey;
            if (!key.matches("[a-zA-Z0-9_./+=-]{1,512}")) throw new Bad(400,"请重新获取二维码");

            JSONObject data = readQr("client/login?t="+System.currentTimeMillis(),
                new FormBody.Builder().add("type","3").add("key",key).build());
            int status = data.optInt("code",800);
            if (status==803) return obj("status",803);
            if (status==801 || status==802) return obj("status",status);
            cloudKey = "";
            String msg = data.optString("message");
            return msg.isEmpty() ? obj("status",status) : obj("status",status,"message",msg);
        }
        if (op.equals("lists")) {
            if (soda) return account.lists(false,p.optString("cursor","0"));
            if (id.isEmpty()) {
                JSONObject response = read(CLOUD+"nuser/account/get");
                JSONObject profile = response.optJSONObject("profile");
                if (profile==null && !music.isEmpty() && response.optInt("code")!=301
                    && response.optInt("code")!=401 && !(response.optInt("code")==200 && response.isNull("account")))
                    throw new Bad(422,"暂时无法获取网易云账号，请稍后重试");
                if (profile==null) { disconnect(false); throw new Bad(401,"请先用网易云音乐扫码登录，或粘贴公开歌单链接"); }
                id = profile.optString("userId");
            }
            int offset = Math.max(0,p.optInt("cursor",0));
            JSONObject d = read(CLOUD+"user/playlist?uid="+number(id)+"&limit=100&offset="+offset);
            return items(d.getJSONArray("playlist"),false,d.optBoolean("more")?String.valueOf(offset+100):"");
        }
        if (op.equals("tracks")) {
            String cursor = number(p.optString("cursor","0"));
            if (soda) {
                JSONObject payload = obj("playlist_id",number(id),"count",50,"cursor",Integer.parseInt(cursor));
                JSONObject data = account.connected() ? account.playlist(payload) :
                    read("https://beta-luna.douyin.com/luna/playlist/detail",payload);
                return sodaTracks(data,cursor);
            }
            JSONObject pl = read(CLOUD+"v6/playlist/detail?id="+number(id)+"&n=1").getJSONObject("playlist");
            JSONArray ids = pl.getJSONArray("trackIds");
            int start = Integer.parseInt(cursor), end = Math.min(ids.length(),start+100);
            if (start>=end) return obj("list",new JSONArray());
            StringJoiner batch = new StringJoiner(",","%5B","%5D");
            for (int i=start;i<end;i++) batch.add(number(ids.getJSONObject(i).optString("id")));
            return items(read(CLOUD+"song/detail?ids="+batch).getJSONArray("songs"),true,
                end<ids.length()?String.valueOf(end):"");
        }
        throw new Bad(400,"未知操作");
    }

    static JSONObject sodaTracks(JSONObject data, String cursor) throws Exception {
        JSONArray songs = new JSONArray(), resources = data.optJSONArray("media_resources");
        if (resources==null) throw new Bad(422,"无法读取汽水歌单，请检查链接或登录后重试");
        for (int i=0;i<resources.length();i++) {
            JSONObject item = resources.optJSONObject(i);
            JSONObject entity = item==null ? null : item.optJSONObject("entity");
            if (entity==null) continue;
            JSONObject wrapper = entity.optJSONObject("track_wrapper");
            JSONObject track = (wrapper==null?entity:wrapper).optJSONObject("track");
            if (track!=null) songs.put(track);
        }
        JSONObject pl = data.optJSONObject("playlist");
        int next = data.optInt("next_cursor");
        return items(songs,true,next>Integer.parseInt(cursor) &&
            (data.optBoolean("has_more") || (pl!=null && next<pl.optInt("count_tracks"))) ? String.valueOf(next):"");
    }

    private JSONObject resolve(String raw) throws Exception {
        SharedLink link = SharedLink.parse(raw);
        for (int i=0;link!=null && i<5;i++) {
            boolean soda = link.provider.equals("汽水音乐");
            if (!soda && !link.provider.equals("网易云音乐")) break;
            HttpUrl u = HttpUrl.get(link.url);
            String host = u.host();
            if (host.equals("163cn.tv") || host.equals("v.douyin.com") ||
                (host.equals("qishui.douyin.com") && u.encodedPath().startsWith("/s/"))) {
                try (Response r = client.newCall(new Request.Builder().url(u).build()).execute()) {
                    if (r.isRedirect()) {
                        String location = r.header("Location");
                        HttpUrl next = location != null && !location.isEmpty() ? u.resolve(location) : null;
                        if (next==null) break;
                        link = SharedLink.parse(next.toString());
                        continue;
                    }
                }
            }
            Matcher m = Pattern.compile(soda ? "(?:[?&/](track_id|music_id|playlist_id|track|playlist)[=/])([0-9]{1,30})(?![0-9])" :
                "/(song|playlist|user/home)(?:/|[?&](?:[^#]*?&)?id=)([0-9]{1,30})(?![0-9])").matcher(link.url);
            if (!m.find()) break;
            String kind = m.group(1);
            String action = kind.startsWith("playlist")?"tracks":kind.equals("user/home")?"lists":"play";
            String name = link.label;
            if (name.equals(link.provider+" · 分享的歌曲")) {
                name = link.provider+" · "+(action.equals("tracks")?"歌单 ":"歌曲 ")+m.group(2);
            }
            return obj("source",soda?"soda":"cloud","op",action,"id",m.group(2),"name",name);
        }
        throw new Bad(400,"无法识别链接，请使用网易云歌曲、歌单、个人主页或汽水歌曲、歌单链接");
    }

    static JSONObject items(JSONArray rows, boolean tracks, String next) throws Exception {
        JSONArray list = new JSONArray();
        for (int i=0;i<rows.length();i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row==null) continue;
            String id = row.optString("id");
            if (!id.matches("[0-9]{1,30}")) continue;
            String name = row.optString("name",id);
            if (tracks) {
                String artist = row.optString("singer");
                JSONArray artists = row.optJSONArray("artists");
                if (artists!=null && artists.length()>0) {
                    JSONObject first = artists.optJSONObject(0);
                    if (first!=null) artist = first.optString("name");
                }
                if (!artist.isEmpty()) name += " · "+artist;
            }
            list.put(obj("id",id,"name",clean(name,110)));
        }
        return obj("list",list,"next",next);
    }

    static final class Audio {
        final String url;
        final boolean full;
        Audio(String url, boolean full) { this.url=url; this.full=full; }
    }

    static Audio chooseAudio(JSONArray streams, long durationMs) {
        Audio sample = null;
        for (int i=0;i<streams.length();i++) {
            JSONObject stream = streams.optJSONObject(i);
            if (stream==null || !stream.optString("PlayAuth").isEmpty()
                || !stream.optString("EncryptionMethod").isEmpty()) continue;
            String url = stream.optString("MainPlayUrl");
            if (!url.startsWith("https://")) continue;
            double length = stream.optDouble("Duration",0)*1000;
            if (durationMs>0 && length>0 && Math.abs(length-durationMs)<=500) return new Audio(url,true);
            if (sample==null) sample = new Audio(url,false);
        }
        return sample;
    }

    private Audio sodaAudio(JSONObject meta) throws Exception {
        JSONObject player = meta.optJSONObject("track_player");
        HttpUrl url = player==null ? null : HttpUrl.parse(player.optString("url_player_info"));
        if (url!=null && url.isHttps() && url.port()==443 &&
            url.host().matches(".*[.](douyin[.]com|volcengineapi[.]com|bytedance[.]com|byteimg[.]com|snssdk[.]com)")) {
            JSONArray streams = read(url.toString()).getJSONObject("Result").getJSONObject("Data").getJSONArray("PlayInfoList");
            JSONObject track = meta.optJSONObject("track");
            if (track==null) {
                JSONObject seo = meta.optJSONObject("seo_track");
                if (seo!=null) track = seo.optJSONObject("track");
            }
            long dur = track==null ? 0 : track.optLong("duration", 0);
            if (dur<=0 && track!=null) dur = track.optLong("duration_ms", 0);
            return chooseAudio(streams, dur);
        }
        return null;
    }

    private Audio sodaAudio(String id) throws Exception {
        Audio audio = null;
        if (account.connected()) {
            try { audio = sodaAudio(account.track(id)); }
            catch (Bad e) { if (e.code==401) throw e; }
            catch (org.json.JSONException ignored) { /* Fall back to the public player. */ }
        }
        if (audio==null) audio = sodaAudio(read("https://beta-luna.douyin.com/luna/h5/seo_track?track_id="+id+"&device_platform=web"));
        if (audio==null) throw new Bad(422,"没有可直接播放的汽水音频，请改用原 App 转播");
        return audio;
    }

    private JSONObject play(boolean soda, String id, String name, boolean start) throws Exception {
        String url;
        boolean sample = false;
        synchronized (this) {
            if (soda) {
                Audio audio = sodaAudio(id);
                url = audio.url;
                sample = !audio.full;
            }
            else {
                JSONObject song = read(CLOUD+"song/enhance/player/url?ids=%5B"+id+"%5D&br=128000").getJSONArray("data").getJSONObject(0);
                if (song.isNull("url") || !song.isNull("freeTrialInfo")) throw new Bad(422,"当前账号无法获取完整歌曲，请使用原 App");
                url = song.getString("url");
            }
        }
        if (name.isEmpty()) name = (soda?"汽水音乐 ":"网易云音乐 ")+id;
        Track track;
        String platform = sample ? "汽水音乐 · 试听" : soda ? "汽水音乐" : "网易云音乐";
        try { track = fetch.download(url,(sample?"试听 · ":"")+name,null,platform); }
        catch (MediaFetch.Failed e) { throw new Bad(422,e.getMessage()); }
        catch (IOException e) { throw new Bad(422,"音频获取失败，请重新选歌"); }
        synchronized (room) {
            if (!room.canStartMusic()) {
                track.dispose();
                throw new Bad(409,"请先停止转播或等待校准结束");
            }
            if (!room.add(track,start)) throw new Bad(413,"队列已满，请移除部分歌曲");
        }
        return track.json();
    }
}


