package syncwave;

import okhttp3.Cookie;
import okhttp3.HttpUrl;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Per-host credentials, independent of the room cache. Only confirmed cookies enter this store. */
public abstract class MusicStore {
    private final Path directory;
    protected MusicStore(File folder) { directory = folder.toPath(); }
    protected abstract byte[] crypt(byte[] input, boolean encrypt) throws Exception;

    private Path file(boolean soda) { return directory.resolve(soda ? "soda.bin" : "cloud.bin"); }

    Map<String,Cookie> load(boolean soda) {
        Map<String,Cookie> result = new HashMap<>();
        Path path = file(soda);
        if (!Files.exists(path)) return result;
        HttpUrl origin = HttpUrl.get(soda ? "https://api.qishui.com/" : "https://music.163.com/");
        try {
            byte[] clear = crypt(Files.readAllBytes(path),false);
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(clear))) {
                if (in.readBoolean()!=soda) throw new IOException();
                while (in.available()>0) {
                    Cookie cookie = Cookie.parse(origin,in.readUTF());
                    if (cookie!=null && cookie.expiresAt()>System.currentTimeMillis())
                        result.put(cookie.name(),cookie);
                }
            }
        } catch (Exception unavailable) {
            result.clear(); // Leave the original intact if the OS key is temporarily unavailable.
        }
        return result;
    }

    void save(boolean soda, Collection<Cookie> cookies) throws Http.Bad {
        try {
            Path path = file(soda);
            if (cookies.isEmpty()) {
                Files.deleteIfExists(path);
                return;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeBoolean(soda);
            for (Cookie cookie : cookies) out.writeUTF(cookie.toString());
            byte[] encrypted = crypt(bytes.toByteArray(),true);
            Files.createDirectories(directory);
            Path tmp = Files.createTempFile(directory,"login-", ".tmp");
            try {
                Files.write(tmp,encrypted);
                Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(tmp); }
        } catch (Exception e) {
            throw new Http.Bad(500,cookies.isEmpty() ? "无法清除本机登录信息，请重试" : "无法加密保存登录信息，请重试");
        }
    }
}
