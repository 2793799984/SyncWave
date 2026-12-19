package syncwave;

import java.nio.file.*;
import java.security.*;
import java.util.Base64;
import java.util.zip.*;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import static syncwave.Util.*;

final class UpdateTests {
    static void run() throws Exception {
        assert Updates.code("1.10.1")>Updates.code("1.9.99");
        Path temp=Files.createTempDirectory(Paths.get("build").toAbsolutePath(),"update test ");
        KeyPairGenerator generator=KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair key=generator.generateKeyPair();
        String pub=Base64.getEncoder().encodeToString(key.getPublic().getEncoded());
        Path zip=temp.resolve("2.0.0-"+Updates.WINDOWS);
        try (ZipOutputStream out=new ZipOutputStream(Files.newOutputStream(zip))) {
            for (String name:new String[]{"app/syncwave.jar","runtime/bin/java.dll","SyncWave.exe"}) {
                out.putNextEntry(new ZipEntry("SyncWave/"+name));
                out.write(utf8("new")); out.closeEntry();
            }
        }
        String hash=String.format("%064x",new java.math.BigInteger(1,MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(zip))));
        byte[] payload=utf8(obj("version","2.0.0",Updates.WINDOWS,obj("size",Files.size(zip),"sha256",hash)).toString());
        Signature signer=Signature.getInstance("SHA256withRSA");
        signer.initSign(key.getPrivate()); signer.update(payload);
        JSONObject envelope=obj("payload",Base64.getEncoder().encodeToString(payload),
            "signature",Base64.getEncoder().encodeToString(signer.sign()));
        Updates client=new Updates(temp.toFile(),false);
        assert client.verify(envelope,pub,"2.0.0")==null;
        assert client.verify(envelope,pub,"2.1.0")==null;
        Updates.Package pkg=client.verify(envelope,pub,"1.9.9");
        assert pkg.valid();
        envelope.put("payload","e30=");
        try {client.verify(envelope,pub,"1.0.0");throw new AssertionError();} catch(GeneralSecurityException expected) {}
        if (System.getProperty("os.name").startsWith("Windows")) {
            Path root=Files.createDirectory(temp.resolve("安装 [test]"));
            Files.createDirectories(root.resolve("app"));
            Files.writeString(root.resolve("app/syncwave.jar"),"old");
            Files.writeString(root.resolve("notes.txt"),"user");
            Path lock=Files.writeString(root.resolve("SyncWave.exe"),"old");
            Path status=zip.resolveSibling(zip.getFileName()+".status");
            try (java.nio.channels.FileChannel channel=java.nio.channels.FileChannel.open(lock,
                    StandardOpenOption.READ,com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE)) {
                assert apply(root,zip,hash)!=0;
                assert Files.readString(root.resolve("app/syncwave.jar")).equals("old");
                String reason=readStatus(status);
                assert !reason.isEmpty() && !"OK".equals(reason) : "Unexpected status: "+reason;
            }
            assert apply(root,zip,hash)==0;
            assert Files.readString(root.resolve("app/syncwave.jar")).equals("new");
            assert Files.readString(root.resolve("notes.txt")).equals("user");
            assert "OK".equals(readStatus(status));
            Path missing=temp.resolve("missing [1].zip");
            Path missingStatus=missing.resolveSibling(missing.getFileName()+".status");
            assert apply(root,missing,hash)!=0;
            assert Files.exists(missingStatus) && !Files.exists(temp.resolve(".status"));
            String missingReason=readStatus(missingStatus);
            assert !missingReason.isEmpty() && !"OK".equals(missingReason) : "Unexpected missing status: "+missingReason;
        }
        byte[] bytes=Files.readAllBytes(zip); bytes[0]^=1; Files.write(zip,bytes);
        assert !pkg.valid();
        client.close();
        System.out.println("PASS update signature, version ordering, digest and platform installer checks");
    }
    static int apply(Path root,Path zip,String hash) throws Exception {
        Process p=Windows.launchUpdate(root,zip,hash,0x7ffffff0L);
        if (!p.waitFor(20,TimeUnit.SECONDS)) throw new AssertionError("Installer timed out");
        if (p.exitValue()!=0) System.out.println(Files.readString(zip.resolveSibling("install.log")));
        return p.exitValue();
    }
    static String readStatus(Path p) throws Exception {
        return new String(Files.readAllBytes(p),java.nio.charset.Charset.defaultCharset()).trim();
    }
}
