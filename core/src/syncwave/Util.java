package syncwave;

import org.json.JSONObject;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

final class Util {
    static final SecureRandom RNG = new SecureRandom();
    private static final long EPOCH = System.nanoTime();

    static double now() {
        return (System.nanoTime() - EPOCH) / 1_000_000.0;
    }

    static double limit(double n, double lo, double hi) {
        return Double.isFinite(n) ? Math.min(hi, Math.max(lo, n)) : lo;
    }

    static String token(int bytes) {
        byte[] buf = new byte[bytes];
        RNG.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }

    static boolean same(String a, String b) {
        return b != null && MessageDigest.isEqual(utf8(a), utf8(b));
    }

    static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    static String clean(String s, int max) {
        String v = s.replaceAll("[\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069]", " ").trim();
        if (v.codePointCount(0, v.length()) > max) v = v.substring(0, v.offsetByCodePoints(0, max));
        return v;
    }

    // Android's org.json declares checked exceptions, the desktop version does not.
    static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
            return o;
        } catch (Exception e) { throw new IllegalArgumentException(e); }
    }

    static ThreadFactory threads(String name) {
        AtomicInteger next = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + "-" + next.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    static boolean lan(InetAddress address) {
        return address instanceof Inet4Address &&
            (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress());
    }

    static List<Inet4Address> interfaces() {
        List<Inet4Address> out = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> all = NetworkInterface.getNetworkInterfaces();
            if (all == null) return out;
            for (NetworkInterface nic : Collections.list(all)) {
                if (!nic.isUp() || nic.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nic.getInetAddresses())) {
                    if (lan(addr) && !addr.isLoopbackAddress()) out.add((Inet4Address) addr);
                }
            }
            out.sort(Comparator.comparingInt(Util::score));
        } catch (Exception ignored) { /* Empty list: show the network troubleshooting message. */ }
        return out;
    }

    private static int score(InetAddress ip) {
        try {
            NetworkInterface nic = NetworkInterface.getByInetAddress(ip);
            String n = (nic.getDisplayName() + " " + nic.getName()).toLowerCase(Locale.ROOT);
            if (n.matches(".*(virtual|vmware|hyper-v|vbox|wsl|tun\\d|vpn|vethernet|docker|zerotier).*")) return 10;
            if (n.matches(".*(wi-fi|wifi|wireless|wlan|802.11).*")) return 0;
        } catch (Exception ignored) {}
        return ip.isLinkLocalAddress() ? 9 : 2;
    }

    static long copy(InputStream in, OutputStream out, long max) throws IOException {
        byte[] buffer = new byte[32768];
        long n = 0;
        for (int read; (read = in.read(buffer)) != -1;) {
            n += read;
            if (n > max) throw new IOException("内容超出大小限制");
            out.write(buffer, 0, read);
        }
        return n;
    }

    static void close(Closeable c) {
        if (c != null) try { c.close(); } catch (IOException ignored) {}
    }
}
