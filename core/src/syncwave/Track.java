package syncwave;

import java.io.*;
import org.json.JSONObject;

import static syncwave.Util.*;

final class Track {
    static final long MAX_SIZE = 64L * 1024 * 1024;
    static final long MAX_ROOM = 256L * 1024 * 1024;
    final String id, name, source;
    final File file;
    final long size;
    double duration;
    final String uri;

    Track(String id, String name, String source, File file, double duration, String uri) {
        this.id = id;
        this.name = clean(name, 120);
        this.source = source;
        this.file = file;
        this.size = file == null ? 0 : file.length();
        this.duration = duration;
        this.uri = uri;
    }

    static Track demo() { return new Track("demo", "潮汐序曲", "SyncWave 原创试听", null, 32000, ""); }
    static Track click() { return new Track("tick", "节拍校准", "每秒一拍 · 30 秒", null, 30000, ""); }

    JSONObject json() {
        return obj("id", id, "name", name, "source", source, "size", size, "ms", duration);
    }

    void dispose() {
        if (file != null) file.delete();
    }

    // Only accept known audio containers. No user-provided names ever become paths or MIME types.
    static boolean audio(File file) throws IOException {
        byte[] b = new byte[16];
        if (file.length() < 32) return false;
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) { in.readFully(b); }
        String h = new String(b, java.nio.charset.StandardCharsets.ISO_8859_1);
        return h.startsWith("ID3") || h.startsWith("fLaC") || h.startsWith("OggS")
            || (h.startsWith("RIFF") && h.startsWith("WAVE", 8))
            || (h.startsWith("FORM") && h.startsWith("AIF", 8))
            || h.startsWith("ftyp", 4)
            || ((b[0] & 255) == 255 && (b[1] & 224) == 224);
    }
}
