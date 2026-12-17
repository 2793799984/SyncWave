package syncwave;

import java.net.URI;
import java.util.Locale;
import java.util.regex.*;
import org.json.JSONObject;

import static syncwave.Util.*;

/** A share page is a request to open the track, never an audio stream. */
public final class SharedLink {
    private static final Pattern URL = Pattern.compile("https?://[a-zA-Z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]+", Pattern.CASE_INSENSITIVE);
    public final String url, provider, label;

    private SharedLink(String url, String provider, String label) {
        this.url = url;
        this.provider = provider;
        this.label = label;
    }

    public static SharedLink parse(String raw) {
        if (raw == null || raw.length() > 4096) return null;
        Matcher m = URL.matcher(raw);
        while (m.find()) {
            String value = m.group().replaceAll("[.,;!')]+$", "");
            try {
                URI uri = new URI(value);
                if (uri.getHost() == null || uri.getUserInfo() != null || uri.getPort() != -1) continue;
                String h = uri.getHost().toLowerCase(Locale.ROOT);
                String provider;
                if (under(h, "music.163.com", "163cn.tv", "y.music.163.com")) provider = "网易云音乐";
                else if (under(h, "y.qq.com", "qqmusic.qq.com", "music.qq.com")) provider = "QQ 音乐";
                else if ((h.equals("www.douyin.com") && uri.getPath().startsWith("/qishui/")) ||
                        under(h, "music.douyin.com", "qishui.douyin.com", "v.douyin.com", "luna-web.douyin.com",
                        "qishui.com", "qishui.cn")) provider = "汽水音乐";
                else continue;
                String label = clean(URL.matcher(raw).replaceAll(" "), 100);
                return new SharedLink("https" + value.substring(value.indexOf(':')), provider,
                    label.isEmpty() ? provider + " · 分享的歌曲" : label);
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static boolean under(String host, String... domains) {
        for (String d : domains) if (host.equals(d) || host.endsWith("." + d)) return true;
        return false;
    }

    JSONObject json() { return obj("url", url, "provider", provider, "label", label); }
}
