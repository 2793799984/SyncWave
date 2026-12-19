package syncwave;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

import static syncwave.Util.*;

final class Http {
    static final class Bad extends IOException {
        final int code;
        Bad(int code, String message) { super(message); this.code = code; }
    }

    static final class Request {
        final String method, path;
        final Map<String, String> headers = new HashMap<>();
        final InputStream in;
        final long length;

        Request(InputStream in) throws IOException {
            this.in = in;
            String[] line = line(in, 2048).split(" ", -1);
            if (line.length != 3 || !line[1].startsWith("/") || !line[2].equals("HTTP/1.1"))
                throw new Bad(400, "请求无效");
            method = line[0];
            path = line[1];
            int budget = 16384;
            while (true) {
                String h = line(in, Math.min(8192, budget));
                if (h.isEmpty()) break;
                budget -= h.length() + 2;
                int i = h.indexOf(':');
                if (i <= 0 || headers.size() >= 70 || budget <= 0) throw new Bad(400, "请求头无效");
                String k = h.substring(0, i).toLowerCase(Locale.ROOT);
                if (!FIELD.matcher(k).matches()) throw new Bad(400, "请求头无效");
                String val = h.substring(i + 1).trim();
                String prev = headers.get(k);
                if (prev != null) {
                    if (k.equals("host") || k.equals("content-length") || k.equals("origin") || k.equals("authorization"))
                        throw new Bad(400, "重复请求头");
                    headers.put(k, prev + ", " + val);
                } else headers.put(k, val);
            }
            if (headers.containsKey("transfer-encoding")) throw new Bad(400, "请指定内容长度");
            try { length = Long.parseLong(get("content-length", "0")); }
            catch (NumberFormatException e) { throw new Bad(400, "长度无效"); }
            if (length < 0 || length > Track.MAX_SIZE) throw new Bad(413, "单曲最大 64 MB");
        }

        String get(String key) { return get(key, ""); }
        String get(String key, String def) { String v = headers.get(key); return v == null ? def : v; }
        void require(String verb) throws Bad { if (!method.equals(verb)) throw new Bad(405, "请求方式无效"); }
        String body(int max) throws IOException {
            if (length > max) throw new Bad(413, "内容过长");
            byte[] bytes = new byte[(int) length];
            new DataInputStream(in).readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
        void save(File file) throws IOException {
            if (length == 0) throw new Bad(400, "请先选择音频文件");
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
                byte[] buf = new byte[32768];
                long left = length;
                while (left > 0) {
                    int n = in.read(buf, 0, (int) Math.min(left, buf.length));
                    if (n < 0) throw new EOFException();
                    out.write(buf, 0, n);
                    left -= n;
                }
            }
        }
    }

    private static final Pattern FIELD = Pattern.compile("[a-z0-9!#$%&'*+.^_\u0060|~-]+");

    private static String line(InputStream in, int cap) throws IOException {
        StringBuilder buf = new StringBuilder();
        for (int c; buf.length() < cap;) {
            c = in.read();
            if (c == -1) throw new EOFException();
            if (c == '\r') {
                int n = in.read();
                if (n == -1) throw new EOFException();
                if (n == '\n') return buf.toString();
                throw new Bad(400, "请求行无效");
            }
            if ((c < 32 && c != '\t') || c == 127) throw new Bad(400, "请求行无效");
            buf.append((char) c);
        }
        throw new Bad(400, "请求过长");
    }

    static void header(OutputStream out, int code, String mime, long size, String extra) throws IOException {
        String reason = code == 200 ? "OK" : code == 204 ? "No Content" : "Error";
        out.write(utf8("HTTP/1.1 " + code + " " + reason + "\r\nContent-Type: " + mime +
            "\r\nContent-Length: " + size + "\r\nConnection: close\r\nCache-Control: no-store\r\n" +
            "X-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\n" +
            "X-Frame-Options: DENY\r\nCross-Origin-Resource-Policy: same-origin\r\n" +
            "Permissions-Policy: microphone=(), camera=(), geolocation=()\r\n" +
            "Content-Security-Policy: default-src 'self'; script-src 'self'; img-src 'self' data:; " +
            "connect-src 'self' ws:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; " +
            "object-src 'none'; base-uri 'none'; form-action 'self'\r\n" + extra + "\r\n"));
    }

    static void answer(OutputStream out, int status, String mime, byte[] bytes) throws IOException {
        header(out, status, mime, bytes.length, "");
        out.write(bytes);
    }

    static void text(OutputStream out, int status, String message) throws IOException {
        answer(out, status, "text/plain; charset=utf-8", utf8(message));
    }

    static void json(OutputStream out, Object obj) throws IOException {
        answer(out, 200, "application/json; charset=utf-8", utf8(obj.toString()));
    }
}
