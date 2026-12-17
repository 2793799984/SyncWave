package syncwave;

import org.json.JSONObject;
import java.net.*;
import java.io.*;
import java.util.*;
import static syncwave.Util.*;

public final class RoomTests {
    private static final class Stub implements Room.Peer, Room.Hooks {
        boolean owner;
        String id=token(5);
        List<JSONObject> inbox=new ArrayList<>();
        Stub(boolean local) { owner=local; }
        public boolean android(){ return true; }
        public boolean casting(){ return false; }
        public void changeCasting(boolean value, Room.Peer owner) {}
        public void sourceVolume(int n) {}
        public String id(){ return id; }
        public InetAddress address(){ return InetAddress.getLoopbackAddress(); }
        public boolean owner(){ return owner; }
        public void send(JSONObject m){ inbox.add(m); }
        public void pcm(byte[] bytes) {}
        JSONObject last(){ return inbox.get(inbox.size()-1); }
    }
    public static void main(String[] args) throws Exception {
        timeline();
        shares();
        SodaTests.run();
        UpdateTests.run();
        xml();
        network();
        acoustic();
        udpSyncCore();
        System.out.println("PASS Java room barrier, device control, shares, UPnP, network policy, acoustic estimator and UDP sync core");
    }

    static void timeline() {
        Stub host = new Stub(true), phone = new Stub(false);
        Room r = new Room(host);
        assert r.attach(host,obj());
        assert r.attach(phone,obj());
        for (Stub p : new Stub[]{host,phone}) r.handle(p,obj("type","hello","name",p.id,"unlocked",true));
        r.handle(host,obj("type","ready","id","demo","ms",32000));
        r.handle(phone,obj("type","play"));
        assert "loading".equals(r.snapshot().optString("mode"));
        r.handle(phone,obj("type","ready","id","wrong","ms",32000));
        assert "loading".equals(r.snapshot().optString("mode"));
        r.handle(phone,obj("type","ready","id","demo","ms",32000));
        assert "playing".equals(r.snapshot().optString("mode"));
        assert r.snapshot().optDouble("at") > now();
        r.handle(phone,obj("type","seek","ms",12000));
        assert r.snapshot().optInt("pos") == 12000;
        r.handle(host,obj("type","pause"));
        assert r.snapshot().optDouble("pos") >= 12000;
        int rev=r.snapshot().optInt("rev");
        r.handle(phone,obj("type","volume","value",200));
        assert r.snapshot().optInt("level")==100;
        assert r.snapshot().optInt("rev")==rev;
        r.handle(phone,obj("type","volume","value",40,"mute",true));
        assert r.beginProbe()==null;
        r.handle(phone,obj("type","volume","value",40));
        String key=r.beginProbe();
        assert key!=null;
        assert host.last().optBoolean("up") && !phone.last().optBoolean("up");
        assert Math.abs(phone.last().optDouble("at") - host.last().optDouble("at") - 450) < 1e-6;
        r.finishProbe("invalid",44);
        assert phone.last().optString("type").equals("probe");
        r.finishProbe(key,-12);
        assert host.last().optInt("delay",-1)==0 && phone.last().optInt("delay")==-12;
        r.live(true,false,0);
        assert r.beginProbe()==null;
        r.handle(host,obj("type","play"));
        assert r.snapshot().optString("mode").equals("paused");
        r.live(false,false,0);
        r.handle(host,obj("type","select","id","tick","play",true));
        r.handle(host,obj("type","ready","id","tick","ms",30000));
        assert r.snapshot().optString("mode").equals("loading");
        r.detach(phone);
        assert r.snapshot().optString("mode").equals("playing");
        r.close();
    }

    static void shares() {
        assert SharedLink.parse("分享《歌曲》 https://163cn.tv/abc/").provider.equals("网易云音乐");
        assert SharedLink.parse("https://c6.y.qq.com/base/fcgi-bin/u?__=a%3Db").provider.equals("QQ 音乐");
        assert SharedLink.parse("来听歌！https://qishui.douyin.com/s/xyz/ 复制后打开").provider.equals("汽水音乐");
        assert SharedLink.parse("https://music.163.com.evil.example/song") == null;
        assert SharedLink.parse("https://y.qq.com@127.0.0.1/x") == null;
        assert SharedLink.parse("file:///tmp/demo") == null;
        assert SharedLink.parse("javascript:alert(1)") == null;
        assert clean("🎵🎼🎶",2).equals("🎵🎼");
    }

    static void xml() throws Exception {
        javax.xml.parsers.DocumentBuilder builder=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder();
        for (String s : UpnpXml.SERVICES) builder.parse(new ByteArrayInputStream(utf8(UpnpXml.scpd(s))));
        builder.parse(new ByteArrayInputStream(utf8(UpnpXml.device("uuid:example"))));
        builder.parse(new ByteArrayInputStream(utf8(UpnpXml.soap("AVTransport","Play",""))));
        assert UpnpXml.parseTime("00:02:03.5")==123500;
        assert UpnpXml.time(123999).equals("00:02:03");
        assert UpnpXml.field("<a:CurrentURI>https://demo?a=1&amp;b=2</a:CurrentURI>","CurrentURI").endsWith("?a=1&b=2");
        assert UpnpXml.field("<title><![CDATA[We & Us]]></title>","title").equals("We & Us");
    }

    static void network() throws Exception {
        InetAddress sender = InetAddress.getByName("192.168.4.42");
        for (String s : new String[]{"127.0.0.1","0.0.0.0","::1","192.168.4.1","169.254.169.254",
            "10.2.3.4","172.20.0.1","239.255.255.250","100.64.1.1","198.18.0.1","255.255.255.255"}) {
            assert !MediaFetch.allowed(InetAddress.getByName(s),sender) : s;
        }
        assert MediaFetch.allowed(sender,sender);
        assert !MediaFetch.allowed(sender,null);
        assert MediaFetch.allowed(InetAddress.getByName("8.8.8.8"),null);
        for (String s : new String[]{"ftp://host/file","https://a:b@example.com/","https://example.com:8443/file"}) {
            try { MediaFetch.validate(s,null); throw new AssertionError(s); }
            catch (MediaFetch.Failed e) { /* expected */ }
        }
        assert MediaFetch.validate("http://192.168.4.42:4500/file",sender).port()==4500;
    }

    static short[] synth(int late, boolean missing, boolean unstable) {
        short[] mic=new short[Acoustic.SAMPLES];
        Random rng=new Random(5);
        for(int i=0;i<mic.length;i++) mic[i]=(short)Math.round(rng.nextGaussian()*130);
        for(int round=0;round<3;round++) for(int side=0;side<2;side++) {
            if (side==1 && missing) continue;
            int at=(980+900*round+side*(450+late+(unstable?round*40:0)))*48+3;
            for(int j=0;j<2160;j++){
                short value=(short)((side==0?8200:1650)*Acoustic.chirp(j/48000.0,side==0));
                mic[at+j]+=value;
                mic[at+j+362]+=(short)(value*.23);
            }
        }
        return mic;
    }

    static void acoustic() {
        for(int d : new int[]{-204,-39,-3,0,8,48,137,223}) {
            Integer result=Acoustic.estimate(synth(d,false,false));
            assert result!=null && Math.abs(result+d)<=1 : "offset "+d+" estimate "+result;
        }
        assert Acoustic.estimate(synth(10,true,false))==null;
        assert Acoustic.estimate(synth(0,false,true))==null;
        assert Acoustic.estimate(new short[Acoustic.SAMPLES])==null;
    }

    static void udpSyncCore() {
        // 1. IMA-ADPCM round-trip on 240-frame stereo sine wave
        byte[] pcm = new byte[240 * 4];
        for (int i = 0; i < 240; i++) {
            short l = (short) Math.round(Math.sin(i * 0.08) * 16000);
            short r = (short) Math.round(Math.cos(i * 0.08) * 16000);
            pcm[i * 4] = (byte) l; pcm[i * 4 + 1] = (byte) (l >>> 8);
            pcm[i * 4 + 2] = (byte) r; pcm[i * 4 + 3] = (byte) (r >>> 8);
        }
        byte[] enc = ImaAdpcm.encodeStereo(pcm, 0, pcm.length, new ImaAdpcm.State());
        assert enc.length == 8 + 240;
        short[] dec = ImaAdpcm.decodeStereo(enc, 0, enc.length, 240);
        assert dec.length == 480;
        double errSum = 0;
        for (int i = 20; i < 240; i++) errSum += Math.abs(dec[i * 2] - (short) ((pcm[i * 4] & 255) | (pcm[i * 4 + 1] << 8)));
        assert errSum / 220.0 < 800.0 : "ADPCM distortion too high";

        // 2. ClockFilter locks offset and tracks skew
        ClockFilter cf = new ClockFilter();
        cf.reset(0);
        for (int i = 0; i < 25; i++) {
            double t0 = 1000.0 + i * 250.0;
            double off = 5000.0 + (t0 - 1000.0) * 0.0001; // +100 ppm skew
            double rtt = (i % 4 == 0) ? 25.0 : 2.0;
            cf.observe(t0, t0 + off + rtt / 2.0, t0 + off + rtt / 2.0 + 0.1, t0 + rtt + 0.1);
        }
        assert cf.locked() && cf.rtt() < 5.0;
        assert Math.abs(cf.nowMs(7000.0) - (7000.0 + 5000.6)) < 0.8;

        // 3. SyncResampler converges under initial drift
        SyncResampler sr = new SyncResampler();
        for (int p = 0; p < 60; p++) sr.pushPcm16(1000.0 + p * 5.0, 80.0, pcm, 0, 240);
        short[] out = new short[240 * 2];
        assert sr.render(out, 240, 1000.0 + 80.0, 1.0f);
        assert Math.abs(sr.errorMs()) < 1.0;

        // 4. Multi-device sequential calibration (host + 3 receivers) and unified liveDelayMs
        Stub host = new Stub(true), r1 = new Stub(false), r2 = new Stub(false), r3 = new Stub(false);
        Room room = new Room(host);
        for (Stub s : new Stub[]{host, r1, r2, r3}) {
            assert room.attach(s, obj());
            room.handle(s, obj("type", "hello", "name", s.id, "unlocked", true));
        }
        room.handle(r2, obj("type", "status", "latency", 90.0, "rtt", 10.0, "delay", -15.0, "udp", true, "unlocked", true));
        assert room.liveDelayMs() >= 130.0 : "liveDelayMs did not cover slow receiver: " + room.liveDelayMs();
        String p1 = room.beginProbe();
        assert p1 != null && r1.last().optBoolean("up") && !r2.last().optBoolean("up");
        room.finishProbe(p1, 14);
        String p2 = room.nextProbe();
        assert p2 != null && r1.last().optBoolean("up") && !r3.last().optBoolean("up");
        room.finishProbe(p2, -9);
        assert room.nextProbe() == null;
        room.close();
    }
}
