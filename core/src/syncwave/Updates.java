package syncwave;

import okhttp3.*;
import org.json.JSONObject;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicBoolean;

/** Fixed release channel. No LAN-supplied URLs, filenames or commands. */
public final class Updates {
    public static final String VERSION = ReleaseInfo.VERSION;
    public static final String ANDROID="SyncWave-Android.apk", WINDOWS="SyncWave-Windows-x64.zip";
    private static final String RELEASES="https://github.com/2793799984/SyncWave/releases/";
    private final OkHttpClient client = new OkHttpClient.Builder().connectTimeout(10,TimeUnit.SECONDS)
        .readTimeout(30,TimeUnit.SECONDS).callTimeout(5,TimeUnit.MINUTES).followSslRedirects(false).build();
    private final AtomicBoolean busy = new AtomicBoolean();
    private final File folder;
    private final String platform;
    private volatile boolean closed;
    private volatile Package ready;
    public Package ready() { return ready; }
    public volatile String status = "当前版本 "+VERSION;

    public Updates(File folder, boolean android) {
        this.folder=folder;
        platform=android?ANDROID:WINDOWS;
    }

    OkHttpClient client() { return client; }

    public static final class Package {
        public final File file;
        public final String version,sha256;
        public final long size;
        private Package(File folder,String name,String version,JSONObject asset) throws Exception {
            this.version=version;
            file=new File(folder,version+"-"+name);
            sha256=asset.getString("sha256");
            size=asset.getLong("size");
            if (!sha256.matches("[a-f0-9]{64}") || size<1 || size>200L*1024*1024)
                throw new GeneralSecurityException();
        }
        public boolean valid() throws Exception {
            if (!file.isFile() || file.length()!=size) return false;
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            try (InputStream in=new FileInputStream(file)) {
                byte[] buf=new byte[65536];
                for (int n;(n=in.read(buf))!=-1;) hash.update(buf,0,n);
            }
            return String.format(Locale.ROOT,"%064x",new java.math.BigInteger(1,hash.digest())).equals(sha256);
        }
    }

    static int code(String version) throws GeneralSecurityException {
        if (!version.matches("[1-9][0-9]{0,3}[.][0-9]{1,2}[.][0-9]{1,2}")) throw new GeneralSecurityException();
        int n=0;
        for (String part:version.split("[.]")) n=n*100+Integer.parseInt(part);
        return n;
    }

    Package verify(JSONObject envelope,String key,String current) throws Exception {
        byte[] bytes=Base64.getDecoder().decode(envelope.getString("payload"));
        Signature sig=Signature.getInstance("SHA256withRSA");
        sig.initVerify(KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(key))));
        sig.update(bytes);
        if (!sig.verify(Base64.getDecoder().decode(envelope.getString("signature")))) throw new GeneralSecurityException();
        JSONObject payload=new JSONObject(new String(bytes,"UTF-8"));
        String version=payload.getString("version");
        return code(version)>code(current) ? new Package(folder,platform,version,payload.getJSONObject(platform)) : null;
    }

    private Response get(String path) throws IOException {
        return client.newCall(new Request.Builder().url(RELEASES+path).header("Cache-Control","no-cache").build()).execute();
    }

    private String fetch(Consumer<String> progress) throws Exception {
        Package pkg;
        try (Response r=get("latest/download/syncwave-update.json")) {
            if (r.code()==404) return "暂无可用的更新清单";
            if (!r.isSuccessful() || r.body()==null) throw new IOException();
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            Util.copy(r.body().byteStream(),bytes,16384);
            pkg=verify(new JSONObject(bytes.toString("UTF-8")),ReleaseInfo.PUBLIC_KEY,VERSION);
        }
        if (pkg==null) return "已是最新版本 "+VERSION;
        if (!pkg.valid()) {
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException();
            File partial=File.createTempFile("download-",".part",folder);
            try {
                progress.accept(status="正在下载 "+pkg.version+"…");
                try (Response r=get("download/v"+pkg.version+"/"+platform);
                     OutputStream out=new BufferedOutputStream(new FileOutputStream(partial))) {
                    if (!r.isSuccessful() || r.body()==null) throw new IOException();
                    if (Util.copy(r.body().byteStream(),out,pkg.size)!=pkg.size) throw new IOException();
                }
                if (closed) throw new IOException();
                Files.move(partial.toPath(),pkg.file.toPath(),StandardCopyOption.REPLACE_EXISTING);
                if (!pkg.valid()) {
                    pkg.file.delete();
                    throw new GeneralSecurityException();
                }
            } finally { partial.delete(); }
        }
        ready=pkg;
        return "新版 "+pkg.version+" 已下载";
    }

    public void check(Consumer<String> progress, Runnable done) {
        if (closed || !busy.compareAndSet(false,true)) return;
        ready=null;
        Util.threads("sw-update").newThread(()->{
            try {
                progress.accept(status="正在检查更新…");
                status=fetch(progress);
            } catch (GeneralSecurityException | IllegalArgumentException e) {
                status="更新校验失败，已阻止安装";
            } catch (Exception e) {
                status="检查或下载失败，请稍后重试";
            } finally {
                busy.set(false);
                if (!closed) done.run();
            }
        }).start();
    }

    public void close() {
        closed=true;
        client.dispatcher().cancelAll();
        client.dispatcher().executorService().shutdown();
        client.connectionPool().evictAll();
    }
}
