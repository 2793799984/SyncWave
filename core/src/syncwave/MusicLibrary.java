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

/** One in-memory library session per room. Never expose provider credentials or signed URLs to peers. */
final class MusicLibrary {
    private static final String CLOUD = "https://music.163.com/api/";
    private final OkHttpClient client = new OkHttpClient.Builder().followRedirects(false)
        .proxy(Proxy.NO_PROXY).connectTimeout(5,TimeUnit.SECONDS).callTimeout(22, TimeUnit.SECONDS).build();
    private final SodaAccount account = new SodaAccount(client);
    private String music = "", cloudKey = "";
    private final MediaFetch fetch;
    private final Room room;

    MusicLibrary(MediaFetch fetch, Room room) { this.fetch = fetch; this.room = room; }

    void close() {
        client.dispatcher().cancelAll();
        synchronized (this) {
            account.disconnect();
            music = cloudKey = "";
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
            if (url.startsWith(CLOUD+"login/qrcode/client/login")) {
                for (Cookie c : Cookie.parseAll(r.request().url(),r.headers()))
                    if (c.name().equals("MUSIC_U")) music = c.value();
            }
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

    synchronized JSONObject run(JSONObject p) throws Exception {
        String op = p.optString("op"), id = p.optString("id"), source = p.optString("source");
        if (op.equals("resolve")) return resolve(p.optString("text"));
        boolean soda = source.equals("soda");
        if (!soda && !source.equals("cloud")) throw new Bad(400,"未知平台");
        if (op.equals("disconnect")) {
            if (soda) account.disconnect(); else music = cloudKey = "";
            return obj();
        }
        if (soda && op.equals("saved")) return account.lists(true,p.optString("cursor","0"));
        if (op.equals("login")) {
            if (soda) return account.login();
            cloudKey = read(CLOUD+"login/qrcode/unikey?type=1&t="+System.currentTimeMillis()).getString("unikey");
            return obj("qr","https://music.163.com/login?codekey="+cloudKey);
        }
        if (op.equals("check")) {
            if (soda) return account.check();
            String key = cloudKey;
            if (!key.matches("[a-zA-Z0-9_./+=-]{1,512}")) throw new Bad(400,"请重新获取二维码");

            int status = read(CLOUD+"login/qrcode/client/login?type=1&key="+key+"&t="+System.currentTimeMillis()).getInt("code");
            return obj("status",status);
        }
        if (op.equals("lists")) {
            if (soda) return account.lists(false,p.optString("cursor","0"));
            if (id.isEmpty()) {
                JSONObject profile = read(CLOUD+"nuser/account/get").optJSONObject("profile");
                if (profile==null) throw new Bad(401,"请先用网易云音乐扫码登录，或输入公开用户 ID");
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
                JSONArray songs = new JSONArray(), resources = data.optJSONArray("media_resources");
                if (resources==null) throw new Bad(422,"无法读取汽水歌单，请检查链接或登录后重试");
                for (int i=0;i<resources.length();i++) {
                    JSONObject entity = resources.getJSONObject(i).optJSONObject("entity");
                    if (entity==null) continue;
                    JSONObject wrapper = entity.optJSONObject("track_wrapper");
                    JSONObject track = (wrapper==null?entity:wrapper).optJSONObject("track");
                    if (track!=null) songs.put(track);
                }
                int next = data.optInt("next_cursor");
                return items(songs,true,next>Integer.parseInt(cursor) &&
                    (data.optBoolean("has_more") || next<data.getJSONObject("playlist").optInt("count_tracks")) ? String.valueOf(next):"");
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
        if (op.equals("play")) return play(soda,number(id),clean(p.optString("name"),110));
        throw new Bad(400,"未知操作");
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
                        HttpUrl next = u.resolve(r.header("Location",""));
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
                if (artists!=null && artists.length()>0) artist = artists.getJSONObject(0).optString("name");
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
            if (track==null && meta.has("seo_track")) track = meta.getJSONObject("seo_track").optJSONObject("track");
            return chooseAudio(streams,track==null?0:track.optLong("duration",track.optLong("duration_ms")));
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

    private JSONObject play(boolean soda, String id, String name) throws Exception {
        String url;
        boolean sample = false;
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
            if (!room.add(track,true)) throw new Bad(413,"队列已满，请移除部分歌曲");
        }
        return track.json();
    }
}


