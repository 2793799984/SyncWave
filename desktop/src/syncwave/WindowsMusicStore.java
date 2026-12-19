package syncwave;

import java.io.*;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import static java.nio.charset.StandardCharsets.US_ASCII;

final class WindowsMusicStore extends MusicStore {
    WindowsMusicStore(File folder) { super(folder); }

    // DPAPI binds the file to the current Windows user. Keep secrets out of command lines.
    protected byte[] crypt(byte[] input, boolean encrypt) throws Exception {
        String script = "$ErrorActionPreference='Stop'; Add-Type -AssemblyName System.Security; "
            + "$data=[Convert]::FromBase64String([Console]::In.ReadToEnd()); "
            + "$result=[Security.Cryptography.ProtectedData]::" + (encrypt?"Protect":"Unprotect")
            + "($data,$null,[Security.Cryptography.DataProtectionScope]::CurrentUser); "
            + "[Console]::Out.Write([Convert]::ToBase64String($result))";
        String shell = System.getenv("SystemRoot")+"\\System32\\WindowsPowerShell\\v1.0\\powershell.exe";
        Process child = new ProcessBuilder(shell,"-NoProfile","-NonInteractive","-WindowStyle","Hidden","-Command",script)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            child.onExit().orTimeout(10,TimeUnit.SECONDS).exceptionally(error -> { child.destroyForcibly(); return null; });
            try (OutputStream stdin = child.getOutputStream()) { stdin.write(Base64.getEncoder().encode(input)); }
            String result = new String(child.getInputStream().readAllBytes(),US_ASCII).trim();
            if (child.waitFor()!=0 || result.isEmpty()) throw new IOException();
            return Base64.getDecoder().decode(result);
        } finally { child.destroyForcibly(); }
    }
}
