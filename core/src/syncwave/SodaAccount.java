package syncwave;

import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import static syncwave.Util.*;
import static syncwave.Http.Bad;

/** Host login. Only api.qishui.com can see the cookies, never the CDN or LAN. */
final class SodaAccount {
    private static final String ORIGIN = "https://api.qishui.com";
    private static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String PASSPORT = "?passport_jssdk_version=2.4.13&passport_jssdk_type=normal"
        + "&is_from_ttaccountsdk=1&aid=386088&is_new_login=1";
    private static final String PC = "?aid=386088&version_code=30020100";
    private final OkHttpClient client;
    private final Map<String,Cookie> pending = new HashMap<>(), active = new HashMap<>();
    private String token = "";
    private double expires;
    private int confirmations;

    SodaAccount(OkHttpClient client) { this.client = client; }

    private MusicStore store;

    void restore(MusicStore store) {
        this.store = store;
        active.putAll(store.load(true));
        if (!connected()) active.clear();
    }

    private void cancel() {
        token = "";
        pending.clear();
        confirmations = 0;
    }

    void disconnect() {
        cancel();
        active.clear();
    }

    boolean connected() {
        Cookie c = active.get("sessionid");
        return c!=null && c.expiresAt()>System.currentTimeMillis();
    }

    private JSONObject request(String path, RequestBody body, boolean login) throws Exception {
        Map<String,Cookie> cookies = login ? pending : active;
        HttpUrl url = HttpUrl.get(ORIGIN+path);
        Request.Builder builder = new Request.Builder().url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", ORIGIN + "/");
        StringJoiner header = new StringJoiner("; ");
        for (Cookie c : cookies.values()) {
            if (c.matches(url) && c.expiresAt()>System.currentTimeMillis()) header.add(c.name()+"="+c.value());
        }
        if (header.length()>0) builder.header("Cookie",header.toString());
        Cookie csrf = cookies.get("passport_csrf_token");
        if (csrf==null) csrf = cookies.get("passport_csrf_token_default");
        if (csrf!=null && !csrf.value().isEmpty() && csrf.expiresAt()>System.currentTimeMillis())
            builder.header("x-tt-passport-csrf-token",csrf.value());
        if (body!=null) builder.post(body);
        try (Response r = client.newCall(builder.build()).execute()) {
            List<Cookie> changes = Cookie.parseAll(url,r.headers());
            for (Cookie c : changes) {
                if (c.value().isEmpty() || c.expiresAt()<=System.currentTimeMillis()) cookies.remove(c.name());
                else cookies.put(c.name(),c);
            }
            if (!login && (r.code()==401 || !connected())) throw expired();
            if (!login && store!=null && !changes.isEmpty()) store.save(true,active.values());
            if (!r.isSuccessful() || r.body()==null) throw new Bad(422,"汽水音乐暂时无法响应，请稍后重试");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            copy(r.body().byteStream(),bytes,12*1024*1024);
            if (bytes.size()==0) throw new Bad(422,"汽水未提供可用数据");
            JSONObject result = new JSONObject(bytes.toString("UTF-8"));
            if (login) {
                JSONObject data = result.optJSONObject("data");
                if (data==null) throw new Bad(422,"汽水登录响应异常，请重新扫码");
                return data;
            }
            int code = result.optInt("status_code");
            if (code==1000016) throw expired();
            if (code!=0) throw new Bad(422,"汽水暂未开放该内容，请在原 App 查看");
            return result;
        } catch (Bad e) { throw e; }
        catch (IOException e) { throw new Bad(422,"连接汽水音乐失败，请检查网络"); }
    }

    private Bad expired() throws Bad {
        if (store!=null) store.save(true,Collections.emptyList());
        active.clear();
        return new Bad(401,"汽水登录已失效，请重新扫码");
    }

    JSONObject login() throws Exception {
        cancel();
        JSONObject data = request("/passport/web/get_qrcode/"+PASSPORT+
            "&next=https%3A%2F%2Fapi.qishui.com&need_logo=false&need_short_url=false",null,true);
        String image = data.optString("qrcode");
        if (!image.isEmpty() && !image.startsWith("data:")) image = "data:image/png;base64," + image;
        String key = data.optString("token");
        if (data.optInt("error_code")!=0 || key.isEmpty() || !image.startsWith("data:image/png;base64,")
            || image.length()>256000) {
            String desc = data.optString("description");
            throw new Bad(422, desc.isEmpty() ? "汽水未返回二维码，请稍后重试" : "汽水获取二维码失败：" + desc);
        }
        token = key;
        expires = now()+300000;
        return obj("image",image);
    }

    JSONObject check() throws Exception {
        if (token.isEmpty() || now()>=expires) { cancel(); return obj("status",800); }
        FormBody form = new FormBody.Builder().add("token",token).add("next",ORIGIN)
            .add("need_logo","false").add("need_short_url","false").add("is_frontier","true")
            .add("is_new_login","1").build();
        JSONObject d = request("/passport/web/check_qrconnect/"+PASSPORT,form,true);
        String state = d.optString("status");
        int code = d.optInt("error_code");
        if (code==7) return obj("status",801,"delay",6000);
        if (code==2046 || "verify".equals(d.optString("account_flow"))) {
            cancel();
            throw new Bad(422,"账号需要额外验证，请在手机 App 完成验证后重新扫码");
        }
        if (!d.optString("captcha").isEmpty()) {
            cancel();
            throw new Bad(422,"汽水音乐触发安全验证，请稍后重试或改用公开链接");
        }
        if (code!=0) {
            cancel();
            String desc = d.optString("description");
            return desc.isEmpty() ? obj("status",code) : obj("status",code,"message",desc);
        }
        if (state.equals("expired") || state.equals("4") || state.equals("refused") || state.equals("5")) {
            cancel();
            return obj("status",800);
        }
        if (!state.matches("new|1|scanned|2|confirmed|3")) {
            cancel();
            return obj("status",800,"message","汽水登录状态异常（"+(state.isEmpty()?"empty":state)+"），请重新扫码");
        }
        if (state.equals("confirmed") || state.equals("3")) {
            Cookie session = pending.get("sessionid");
            if (session!=null && session.matches(HttpUrl.get(ORIGIN+"/luna/pc/me/playlist"))) {
                if (store!=null) store.save(true,pending.values());
                active.clear();
                active.putAll(pending);
                cancel();
                return obj("status",803);
            }
            if (++confirmations>=4) {
                cancel();
                throw new Bad(422,"已确认但未收到汽水登录凭据，请重新扫码");
            }
            return obj("status",802);
        }
        return obj("status",state.equals("scanned") || state.equals("2") ? 802 : 801);
    }

    JSONObject lists(boolean saved, String cursor) throws Exception {
        if (!connected()) throw new Bad(400,"请先用抖音扫码登录汽水音乐");
        String path = saved ? "collection/mixed" : "playlist";
        JSONObject result = request("/luna/pc/me/"+path+PC+"&cursor="+MusicLibrary.number(cursor)+"&count=100",null,false);
        JSONArray rows = result.optJSONArray(saved?"mixed_collections":"playlists");
        if (rows==null && result.optInt("total_num",-1)!=0) throw new Bad(422,"汽水未返回歌单，请刷新或重新登录");
        JSONArray normalized = new JSONArray();
        for (int i=0;rows!=null && i<rows.length();i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row==null) continue;
            if (saved || row.has("playlist")) row = row.optJSONObject("playlist");
            if (row==null) continue;
            String id = row.optString("id");
            normalized.put(obj("id",id,"name",row.optString("title",row.optString("name",id))));
        }
        String next = result.optString("next_cursor");
        return MusicLibrary.items(normalized,false,result.optBoolean("has_more") && !next.equals(cursor)
            && next.matches("[0-9]{1,30}") ? next : "");
    }

    JSONObject playlist(JSONObject payload) throws Exception {
        return request("/luna/playlist/detail"+PC,RequestBody.create(payload.toString(),MediaType.get("application/json")),false);
    }

    JSONObject track(String id) throws Exception {
        return request("/luna/pc/track_v2"+PC+"&media_type=track&track_id="+MusicLibrary.number(id),null,false);
    }
}
