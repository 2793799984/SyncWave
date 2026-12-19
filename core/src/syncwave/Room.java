package syncwave;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.InetAddress;
import java.util.*;

import static syncwave.Util.*;

/**
 * The authoritative timeline uses milliseconds from a monotonic origin. This lock never
 * performs a network write. Each peer has its own bounded, non-blocking output queue.
 */
final class Room {
    interface Peer {
        String id();
        InetAddress address();
        boolean owner();
        void send(JSONObject message);
        void pcm(byte[] frame);
    }

    interface Hooks {
        boolean android();
        boolean casting();
        void changeCasting(boolean enabled, Peer owner);
        void sourceVolume(int percent);
        default boolean mediaAllowed() { return false; }
        default void mediaButton(String action) {}
        default double udpLiveDelayMs() { return 65.0; }
        default void requestCalibration(Peer owner) { error(owner, "请在建房设备上校准"); }
    }

    static final class Member {
        String name = "新设备", ready = "", error = "";
        double latency, rtt, errorMs, delay;
        boolean unlocked, udp, playback = true, admin;
        double statusAt;
        void timing(JSONObject m) {
            latency = limit(m.optDouble("latency", latency), 0, 600);
            rtt = limit(m.optDouble("rtt", rtt), 0, 2000);
            delay = limit(m.optDouble("delay", delay), -250, 250);
        }
        JSONObject json(Peer peer, String current) {
            return obj("id", peer.id(), "name", name, "owner", peer.owner(), "admin", peer.owner() || admin,
                "unlocked", unlocked, "udp", udp, "playback", playback, "delay", Math.round(delay),
                "latency", Math.round(latency), "rtt", Math.round(rtt), "drift", Math.round(errorMs),
                "ready", ready.equals(current), "error", error);
        }
    }

    private final Hooks hooks;
    private final Map<Peer, Member> members = new LinkedHashMap<>();
    private final List<Track> queue = new ArrayList<>();
    private final Track demo = Track.demo(), click = Track.click();
    private Track current = demo;
    private String mode = "paused", repeat = "list";
    private int volume = 58, revision;
    private double at, pos, volumeAt, deadline, lastStats, lastMediaKey;
    private boolean muted, live, linkVolume, dirty, closed, defaultAdmin;
    private SharedLink suggestion;
    private String liveStatus = "";
    private String probeId;
    private Peer reference, listener;
    private final Deque<Peer> probeQueue = new ArrayDeque<>();
    private double probeDeadline;
    private double smoothLiveDelay = 75.0;
    private double lastDelayAt = Double.NaN;

    Room(Hooks hooks) { this.hooks = hooks; }

    synchronized boolean attach(Peer peer, JSONObject welcome) {
        if (members.size() >= 12 || closed) return false;
        Member m = new Member();
        m.admin = peer.owner() || defaultAdmin;
        members.put(peer, m);
        peer.send(welcome);
        broadcast();
        return true;
    }

    synchronized void detach(Peer peer) {
        if (members.remove(peer) != null && !closed) {
            if (probeId != null && (peer == reference || peer == listener)) finishProbe(probeId, null);
            tryStart(now());
            broadcast();
        }
    }

    synchronized boolean paired(InetAddress a) {
        for (Peer peer : members.keySet()) if (a.equals(peer.address())) return true;
        return false;
    }

    synchronized boolean isAdmin(String peerId, InetAddress a) {
        if (peerId == null || peerId.isEmpty() || a == null) return false;
        for (Map.Entry<Peer, Member> e : members.entrySet()) {
            Peer p = e.getKey();
            if (peerId.equals(p.id()) && a.equals(p.address())) return p.owner() || e.getValue().admin;
        }
        return false;
    }

    synchronized void defaultAdmin(boolean enabled) {
        if (defaultAdmin == enabled) return;
        defaultAdmin = enabled;
        broadcast();
    }

    synchronized Track find(String id) {
        if (demo.id.equals(id)) return demo;
        if (click.id.equals(id)) return click;
        for (Track t : queue) if (t.id.equals(id)) return t;
        return null;
    }

    synchronized boolean canStartMusic() { return !live && probeId == null && !closed; }

    synchronized boolean add(Track t, boolean start) {
        long total = t.size;
        for (Track other : queue) total += other.size;
        if (closed || total > Track.MAX_ROOM || queue.size() >= 40) {
            t.dispose();
            return false;
        }
        queue.add(t);
        if (!live && (start || (queue.size() == 1 && mode.equals("paused") && current.file == null))) {
            select(t, start);
        }
        broadcast();
        return true;
    }

    synchronized void handle(Peer peer, JSONObject m) {
        Member who = members.get(peer);
        if (who == null || closed) return;
        String type = m.optString("type", "");
        if (probeId != null && !type.equals("hello") && !type.equals("status") && !type.equals("ready")) {
            error(peer, "正在校准扬声器，请稍候");
            return;
        }
        switch (type) {
            case "hello":
                who.name = clean(m.optString("name", "设备"), 30);
                if (who.name.isEmpty()) who.name = "设备";
                who.unlocked = m.optBoolean("unlocked", false);
                if (m.has("playback")) {
                    who.playback = m.optBoolean("playback", who.playback);
                    if (!who.playback) { who.ready = ""; who.error = ""; }
                }
                tryStart(now());
                break;
            case "playback": {
                String targetId = m.optString("id", peer.id());
                if (!peer.owner() && !who.admin && !targetId.equals(peer.id())) {
                    error(peer, "仅房主可控制其他设备的播放开关");
                    return;
                }
                setPlayback(targetId, m.optBoolean("enabled", true));
                break;
            }
            case "permission":
                if (!peer.owner()) { error(peer, "仅建房设备可管理成员权限"); return; }
                if (m.has("defaultAdmin")) defaultAdmin = m.optBoolean("defaultAdmin", defaultAdmin);
                if (m.has("id")) setAdmin(m.optString("id", ""), m.optBoolean("admin", false));
                break;
            case "status":
                if (now() - who.statusAt < 300 && who.statusAt != 0) return;
                who.statusAt = now();
                who.timing(m);
                who.errorMs = limit(m.optDouble("drift", 0), -500, 500);
                who.udp = m.optBoolean("udp", who.udp);
                who.unlocked = m.optBoolean("unlocked", false);
                dirty = true;
                return;
            case "ready":
                if (!who.playback || !current.id.equals(m.optString("id", ""))) return;
                double ms = m.optDouble("ms", 0);
                who.error = clean(m.optString("error", ""), 80);
                if (!who.error.isEmpty() || !Double.isFinite(ms) || ms < 100 || ms > 1800000) {
                    who.ready = "";
                    if (who.error.isEmpty()) who.error = "时长不支持";
                } else {
                    // Initial status can predate audio unlock or be rate-limited.
                    who.timing(m);
                    if (current.duration == 0) current.duration = ms;
                    who.ready = current.id;
                }
                tryStart(now());
                break;
            case "calibrate":
                if (!peer.owner() || !who.unlocked || !who.playback || live || hooks.android()) {
                    error(peer, "请在建房设备上开启声音后校准");
                } else hooks.requestCalibration(peer);
                return;
            case "volume":
                setVolume((int) limit(m.optDouble("value", volume), 0, 100), m.optBoolean("mute", false));
                break;
            case "media":
                String action = m.optString("action","");
                if (live && hooks.mediaAllowed() && now() - lastMediaKey > 350 &&
                    Arrays.asList("toggle","prev","next").contains(action)) {
                    lastMediaKey = now();
                    hooks.mediaButton(action);
                }
                return;
            case "share":
                SharedLink link = SharedLink.parse(m.optString("text", ""));
                if (link == null) { error(peer, "没有识别到音乐分享链接"); return; }
                suggestion = link;
                break;
            case "dismiss":
                suggestion = null;
                break;
            case "cast":
                if (!peer.owner() && !who.admin) { error(peer, "需要房主权限才能开启投放，请在建房设备授权"); return; }
                hooks.changeCasting(m.optBoolean("enabled", false), peer);
                return;
            case "repeat":
                String nextMode = m.optString("value", "list");
                if (Arrays.asList("list", "one", "stop").contains(nextMode)) repeat = nextMode;
                break;
            case "remove":
                Track old = find(m.optString("id", ""));
                if (old == null || old.file == null) return;
                int i = queue.indexOf(old);
                queue.remove(old);
                if (old == current) select(queue.isEmpty() ? demo : queue.get(i % queue.size()), false);
                old.dispose();
                break;
            default:
                if (live) { error(peer, "实时转播中，请在音源 App 控制播放或先停止转播"); return; }
                switch (type) {
                    case "play": play(); break;
                    case "pause": pause(); break;
                    case "seek": seek(m.optDouble("ms", 0)); break;
                    case "next": step(1, true); break;
                    case "prev": step(-1, true); break;
                    case "select":
                        Track t = find(m.optString("id", ""));
                        if (t == null) { error(peer, "这首歌已从队列移除"); return; }
                        select(t, m.optBoolean("play", true));
                        break;
                    default: return;
                }
        }
        broadcast();
    }

    static void error(Peer who, String message) { who.send(obj("type", "error", "message", message)); }

    private void select(Track t, boolean play) {
        if (t != current) {
            current = t;
            for (Member p : members.values()) { p.ready = ""; p.error = ""; }
        }
        pos = at = 0;
        mode = "paused";
        revision++;
        if (play && !live) play();
    }

    private void play() {
        if (mode.equals("playing")) return;
        if (pos >= current.duration - 1) pos = 0;
        mode = "loading";
        deadline = now() + 12000;
        revision++;
        tryStart(now());
    }

    private void setAdmin(String id, boolean enabled) {
        for (Map.Entry<Peer, Member> e : members.entrySet()) {
            Peer p = e.getKey();
            if (!p.id().equals(id) || p.owner()) continue;
            e.getValue().admin = enabled;
            return;
        }
    }

    private void setPlayback(String id, boolean enabled) {
        for (Map.Entry<Peer, Member> e : members.entrySet()) {
            if (!e.getKey().id().equals(id)) continue;
            Member target = e.getValue();
            if (target.playback == enabled) return;
            target.playback = enabled;
            if (!enabled) { target.ready = ""; target.error = ""; }
            tryStart(now());
            return;
        }
    }

    // Wait for active listeners, never block the room indefinitely on a sleeping tab.
    private boolean tryStart(double time) {
        if (!mode.equals("loading")) return false;
        int ready = 0, missing = 0;
        for (Member p : members.values()) {
            if (!p.unlocked || !p.playback) continue;
            if (p.ready.equals(current.id)) ready++;
            else if (p.error.isEmpty()) missing++;
        }
        if (time < deadline && (missing > 0 || ready == 0)) return false;
        if (ready == 0 || current.duration <= 0) {
            mode = "paused";
            for (Peer p : members.keySet()) error(p, "没有可播放的设备，请至少开启一台设备的播放并启用声音");
        } else {
            mode = "playing";
            at = time + lead();
        }
        revision++;
        return true;
    }

    private double lead() {
        double ms = 115;
        int players = 0;
        for (Member m : members.values()) {
            if (m.unlocked && m.playback && m.ready.equals(current.id)) {
                players++;
                double negDelay = Math.max(0, -m.delay);
                ms = Math.max(ms, 85 + m.latency + negDelay + Math.min(140, m.rtt * 1.2));
            }
        }
        // Leave a mobile browser time for a Wi-Fi wakeup and an audio callback.
        return Math.min(Math.max(ms, players > 1 ? 200 : 115), 1050);
    }

    /** Authoritative room-wide live playout delay so every receiver aligns to the exact same instant. */
    synchronized double liveDelayMs() {
        double udpDelay = hooks.udpLiveDelayMs();
        double need = Double.isFinite(udpDelay) ? Math.max(65.0, udpDelay) : 65.0;
        for (Map.Entry<Peer, Member> e : members.entrySet()) {
            if (e.getKey().owner()) continue;
            Member m = e.getValue();
            if (!m.unlocked || !m.playback) continue;
            double negDelay = Math.max(0.0, -m.delay);
            double margin = m.udp ? 24.0 : 38.0;
            double target = m.latency + Math.min(90.0, m.rtt * 0.5) + margin + negDelay;
            if (target > need) need = target;
        }
        need = Math.min(350.0, Math.max(65.0, Math.ceil(need)));
        double t = now();
        double dt = Double.isNaN(lastDelayAt) ? 0.0 : Math.max(0.0, t - lastDelayAt);
        lastDelayAt = t;
        if (need >= smoothLiveDelay) {
            smoothLiveDelay = need;
        } else if (dt > 0.0) {
            double alpha = 1.0 - Math.exp(-dt / 450.0);
            smoothLiveDelay += (need - smoothLiveDelay) * alpha;
        }
        return smoothLiveDelay;
    }

    private double position(double time) {
        return Math.min(current.duration, pos + (mode.equals("playing") ? Math.max(0, time - at) : 0));
    }

    private void pause() {
        if (mode.equals("paused")) return;
        atPause(mode.equals("playing") ? now() + lead() : now());
    }

    private void atPause(double when) {
        pos = position(when);
        at = when;
        mode = "paused";
        revision++;
    }

    private void seek(double ms) {
        if (current.duration <= 0) return;
        pos = limit(ms, 0, Math.max(0, current.duration - 1));
        at = now() + (mode.equals("playing") ? lead() : 0);
        revision++;
    }

    private void step(int direction, boolean manual) {
        int i = queue.indexOf(current);
        if (i < 0 && (queue.isEmpty() || !manual)) {
            select(current, false);
        } else if (!manual && repeat.equals("one")) {
            select(current, true);
        } else if (!manual && repeat.equals("stop") && i == queue.size() - 1) {
            select(current, false);
        } else {
            int j = i < 0 ? (direction > 0 ? 0 : queue.size() - 1) : (i + direction + queue.size()) % queue.size();
            select(queue.get(j), true);
        }
    }

    private void setVolume(int percent, boolean mute) {
        volume = percent;
        muted = mute;
        volumeAt = now() + 45;
        if (live && linkVolume) hooks.sourceVolume(muted ? 0 : volume);
    }

    synchronized void tick() {
        double t = now();
        if (closed) return;
        if (probeId != null && t > probeDeadline) finishProbe(probeId, null);
        boolean changed = tryStart(t);
        if (mode.equals("playing") && t >= at + current.duration - pos) {
            step(1, false);
            changed = true;
        }
        if (changed || (dirty && t - lastStats >= 1500)) broadcast();
    }

    synchronized JSONObject snapshot() {
        JSONArray tracks = new JSONArray(), devices = new JSONArray();
        for (Track t : queue) tracks.put(t.json());
        for (Map.Entry<Peer,Member> e : members.entrySet()) devices.put(e.getValue().json(e.getKey(), current.id));
        return obj("type", "state", "rev", revision, "mode", mode, "at", at, "pos", pos,
            "track", current.json(), "queue", tracks, "devices", devices, "repeat", repeat,
            "level", volume, "muted", muted, "levelAt", volumeAt, "live", live, "liveStatus", liveStatus,
            "liveDelay", Math.round(liveDelayMs()),
            "linkVolume", linkVolume, "canControl",live && hooks.mediaAllowed(),"cast", hooks.casting(),
            "defaultAdmin", defaultAdmin,
            "suggestion", suggestion == null ? JSONObject.NULL : suggestion.json());
    }

    synchronized void broadcast() {
        dirty = false;
        lastStats = now();
        JSONObject state = snapshot();
        for (Peer p : members.keySet()) p.send(state);
    }

    synchronized void notice(String message) {
        for (Peer p : members.keySet()) p.send(obj("type", "notice", "message", message));
    }

    synchronized void network(JSONArray urls) {
        for (Peer p : members.keySet()) p.send(obj("type", "network", "urls", urls));
    }

    synchronized void share(SharedLink shared) {
        suggestion = shared;
        broadcast();
    }

    synchronized void live(boolean active, boolean linked, int currentLevel) {
        if (active && probeId != null) finishProbe(probeId, null);
        if (active && !live) atPause(now());
        live = active;
        linkVolume = linked && active;
        liveStatus = active ? "等待音源" : "";
        if (linkVolume) {
            volume = (int) limit(currentLevel, 0, 100);
            muted = false;
            volumeAt = now();
        }
        revision++;
        broadcast();
    }

    synchronized void liveStatus(String status) {
        if (live && !liveStatus.equals(status)) {
            liveStatus = status;
            broadcast();
        }
    }

    synchronized void sourceChanged(int percent) {
        if (!live || !linkVolume || percent == (muted ? 0 : volume)) return;
        volume = (int) limit(percent, 0, 100);
        muted = false;
        volumeAt = now();
        broadcast();
    }

    synchronized void pcm(byte[] frame) {
        if (!live) return;
        for (Map.Entry<Peer, Member> e : members.entrySet()) {
            Peer p = e.getKey();
            if (!p.owner() && e.getValue().playback && !e.getValue().udp) p.pcm(frame);
        }
    }

    synchronized boolean live() { return live; }
    synchronized String beginProbe() { return beginProbe(null); }

    // Native callers start capture only after explicit microphone consent.
    synchronized String beginProbe(Peer desktop) {
        if (closed || probeId != null || live || members.size() < 2 || muted || volume < 10)
            return null;
        if (!hooks.android() && (desktop == null || !desktop.owner())) return null;
        Peer owner = null;
        boolean relayOnly = false;
        List<Peer> guests = new ArrayList<>();
        for (Map.Entry<Peer, Member> e : members.entrySet()) {
            Member m = e.getValue();
            if (!m.unlocked || !m.playback) continue;
            if (e.getKey().owner()) {
                if (desktop == null || desktop == e.getKey()) owner = e.getKey();
            } else {
                // Native iOS also uses UDP for clock sync while playing decoded songs.
                boolean receiver = m.udp && !m.ready.equals(current.id);
                if (desktop != null && receiver) continue;
                relayOnly |= receiver;
                guests.add(e.getKey());
            }
        }
        probeQueue.clear();
        if (desktop == null && (relayOnly || owner == null) && guests.size() >= 2) {
            reference = guests.get(0);
            for (int i = 1; i < guests.size(); i++) probeQueue.addLast(guests.get(i));
        } else {
            if (owner == null || guests.isEmpty()) return null;
            reference = owner;
            probeQueue.addAll(guests);
        }
        atPause(now());
        broadcast();
        return launchNextProbe();
    }

    synchronized String nextProbe() {
        if (closed || probeId != null || reference == null || !members.containsKey(reference)) return null;
        return launchNextProbe();
    }

    synchronized boolean probing(String id) { return !closed && id != null && id.equals(probeId); }

    private String launchNextProbe() {
        while (!probeQueue.isEmpty()) {
            Peer next = probeQueue.pollFirst();
            if (members.containsKey(next)) {
                listener = next;
                probeId = token(9);
                double at = now() + 900;
                probeDeadline = at + 9000;
                reference.send(obj("type", "probe", "id", probeId, "at", at, "up", true));
                listener.send(obj("type", "probe", "id", probeId, "at", at + 450, "up", false));
                return probeId;
            }
        }
        reference = listener = null;
        return null;
    }

    synchronized void finishProbe(String id, Integer remoteDelay) {
        if (id == null || !id.equals(probeId)) return;
        Member refM = reference != null ? members.get(reference) : null;
        Member lstM = listener != null ? members.get(listener) : null;
        if (remoteDelay == null) {
            notice("校准未完成，已保留原设置。请靠近设备并保持安静。");
            probeQueue.clear();
        } else {
            if (refM != null) refM.delay = 0;
            if (lstM != null) lstM.delay = remoteDelay;
            reference.send(obj("type", "calibrated", "id", id, "delay", 0, "remote", remoteDelay));
            listener.send(obj("type", "calibrated", "id", id, "delay", remoteDelay, "remote", remoteDelay));
        }
        listener = null;
        probeId = null;
        if (probeQueue.isEmpty()) reference = null;
    }

    synchronized void cue(Track t) {
        if (!live && queue.contains(t)) { select(t, false); broadcast(); }
    }
    synchronized double elapsed() { return position(now()); }
    synchronized String uri() { return current.uri; }
    synchronized void transport(String action, int number) {
        if (probeId != null) return;
        switch (action) {
            case "SetVolume": setVolume(Math.max(0, Math.min(100, number)), false); break;
            case "SetMute": setVolume(volume, number != 0); break;
            case "Play": if (!live) play(); break;
            case "Pause": if (!live) pause(); break;
            case "Stop": if (!live) { pause(); seek(0); } break;
            case "Seek": if (!live) seek(number); break;
            case "Next": if (!live) step(1, true); break;
            case "Previous": if (!live) step(-1, true); break;
            default: return;
        }
        broadcast();
    }

    synchronized void close() {
        closed = true;
        for (Track t : queue) t.dispose();
        queue.clear();
        members.clear();
    }
}

