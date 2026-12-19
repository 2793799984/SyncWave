import Foundation

struct TrackInfo: Identifiable, Equatable {
    let id: String
    let name: String
    let source: String
    let size: Int64
    let ms: Double

    static let demo = TrackInfo(
        id: "demo",
        name: "潮汐序曲",
        source: "SyncWave 原创试听",
        size: 0,
        ms: 32000
    )

    var displayName: String {
        let exts = [".mp3", ".flac", ".wav", ".m4a", ".mp4", ".aac", ".opus", ".aiff", ".ogg"]
        let lower = name.lowercased()
        for ext in exts where lower.hasSuffix(ext) {
            return String(name.dropLast(ext.count))
        }
        return name
    }

    var sizeText: String? {
        guard size > 0 else { return nil }
        return String(format: "%.1f MB", Double(size) / 1_048_576.0)
    }

    var detailText: String {
        if let sizeText {
            return "\(source)  ·  \(sizeText)"
        }
        return source
    }

    static func parse(_ dict: [String: Any]) -> TrackInfo {
        TrackInfo(
            id: dict["id"] as? String ?? "demo",
            name: dict["name"] as? String ?? "潮汐序曲",
            source: dict["source"] as? String ?? "",
            size: (dict["size"] as? NSNumber)?.int64Value ?? 0,
            ms: (dict["ms"] as? NSNumber)?.doubleValue ?? 0
        )
    }
}

struct DeviceInfo: Identifiable, Equatable {
    let id: String
    let name: String
    let owner: Bool
    let unlocked: Bool
    let udp: Bool
    let playback: Bool
    let delay: Double
    let latency: Double
    let rtt: Double
    let drift: Double
    let ready: Bool
    let error: String

    var isDesktop: Bool {
        let lower = name.lowercased()
        return lower.contains("windows") || lower.contains("mac") ||
            lower.contains("pc") || lower.contains("电脑") || lower.contains("linux")
    }

    static func parse(_ dict: [String: Any]) -> DeviceInfo {
        DeviceInfo(
            id: dict["id"] as? String ?? "",
            name: dict["name"] as? String ?? "设备",
            owner: dict["owner"] as? Bool ?? false,
            unlocked: dict["unlocked"] as? Bool ?? false,
            udp: dict["udp"] as? Bool ?? false,
            playback: dict["playback"] as? Bool ?? true,
            delay: (dict["delay"] as? NSNumber)?.doubleValue ?? 0,
            latency: (dict["latency"] as? NSNumber)?.doubleValue ?? 0,
            rtt: (dict["rtt"] as? NSNumber)?.doubleValue ?? 0,
            drift: (dict["drift"] as? NSNumber)?.doubleValue ?? 0,
            ready: dict["ready"] as? Bool ?? false,
            error: dict["error"] as? String ?? ""
        )
    }
}

struct SuggestionInfo: Equatable {
    let url: String
    let provider: String
    let label: String

    static func parse(_ dict: [String: Any]?) -> SuggestionInfo? {
        guard let dict, let url = dict["url"] as? String, !url.isEmpty else { return nil }
        return SuggestionInfo(
            url: url,
            provider: dict["provider"] as? String ?? "音乐分享",
            label: dict["label"] as? String ?? url
        )
    }
}

struct RoomWelcome: Equatable {
    let id: String
    let owner: Bool
    let android: Bool
    var urls: [String]
    let key: String
    let pin: String
    let installer: String
    let udpPort: Int
}

enum RepeatMode: String {
    case list, one, stop

    var next: RepeatMode {
        switch self {
        case .list: return .one
        case .one: return .stop
        case .stop: return .list
        }
    }

    var title: String {
        switch self {
        case .list: return "列表循环"
        case .one: return "单曲循环"
        case .stop: return "顺序播放，到末尾停止"
        }
    }

    var systemImage: String {
        switch self {
        case .list: return "repeat"
        case .one: return "repeat.1"
        case .stop: return "arrow.right.to.line"
        }
    }
}

struct RoomState: Equatable {
    let rev: Int
    let mode: String
    let at: Double
    let pos: Double
    let track: TrackInfo
    let queue: [TrackInfo]
    let devices: [DeviceInfo]
    let repeatMode: RepeatMode
    let level: Int
    let muted: Bool
    let levelAt: Double
    let live: Bool
    let liveStatus: String
    let liveDelay: Double
    let linkVolume: Bool
    let canControl: Bool
    let cast: Bool
    let suggestion: SuggestionInfo?
}

extension RoomState {
    static func parse(_ dict: [String: Any]) -> RoomState {
        let trackDict = dict["track"] as? [String: Any] ?? [:]
        let queueArr = dict["queue"] as? [[String: Any]] ?? []
        let devicesArr = dict["devices"] as? [[String: Any]] ?? []
        let repeatRaw = dict["repeat"] as? String ?? "list"
        return RoomState(
            rev: (dict["rev"] as? NSNumber)?.intValue ?? 0,
            mode: dict["mode"] as? String ?? "paused",
            at: (dict["at"] as? NSNumber)?.doubleValue ?? 0,
            pos: (dict["pos"] as? NSNumber)?.doubleValue ?? 0,
            track: TrackInfo.parse(trackDict),
            queue: queueArr.map(TrackInfo.parse),
            devices: devicesArr.map(DeviceInfo.parse),
            repeatMode: RepeatMode(rawValue: repeatRaw) ?? .list,
            level: (dict["level"] as? NSNumber)?.intValue ?? 58,
            muted: dict["muted"] as? Bool ?? false,
            levelAt: (dict["levelAt"] as? NSNumber)?.doubleValue ?? 0,
            live: dict["live"] as? Bool ?? false,
            liveStatus: dict["liveStatus"] as? String ?? "",
            liveDelay: (dict["liveDelay"] as? NSNumber)?.doubleValue ?? 75,
            linkVolume: dict["linkVolume"] as? Bool ?? false,
            canControl: dict["canControl"] as? Bool ?? false,
            cast: dict["cast"] as? Bool ?? false,
            suggestion: SuggestionInfo.parse(dict["suggestion"] as? [String: Any])
        )
    }

    func position(atRoomMs now: Double) -> Double {
        let elapsed = mode == "playing" ? max(0, now - at) : 0
        let upper = track.ms > 0 ? track.ms : Double.greatestFiniteMagnitude
        return min(upper, max(0, pos + elapsed))
    }
}

enum ActiveSheet: String, Identifiable {
    case invite, adjust, share, source, help, scanner
    var id: String { rawValue }
}

struct SavedRoom: Codable, Equatable {
    let host: String
    let port: Int
    let key: String

    var displayAddress: String {
        "http://\(host):\(port)/"
    }
}

func formatClockText(_ ms: Double) -> String {
    guard ms.isFinite, ms > 0 else { return "0:00" }
    let total = Int(floor(ms / 1000.0))
    return String(format: "%d:%02d", total / 60, total % 60)
}
