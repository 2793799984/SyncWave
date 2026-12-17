import Foundation

enum RoomAPIError: LocalizedError {
    case message(String)

    var errorDescription: String? {
        switch self {
        case .message(let text): return text
        }
    }
}

enum RoomAPI {
    static let maxUploadBytes: Int64 = 64 * 1024 * 1024

    static func pair(host: String, port: Int, pin: String) async throws -> String {
        guard let url = URL(string: "http://\(host):\(port)/pair") else {
            throw RoomAPIError.message("地址格式无效")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 10
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = Data(pin.utf8)
        let (data, resp) = try await URLSession.shared.data(for: req)
        guard let http = resp as? HTTPURLResponse, http.statusCode == 200 else {
            let msg = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines)
            throw RoomAPIError.message((msg?.isEmpty == false) ? msg! : "房间码不正确")
        }
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let key = obj["key"] as? String, !key.isEmpty else {
            throw RoomAPIError.message("配对响应无效")
        }
        return key
    }

    static func fetchTrack(host: String, port: Int, key: String, id: String) async throws -> Data {
        guard let url = URL(string: "http://\(host):\(port)/api/track/\(id)") else {
            throw RoomAPIError.message("曲目地址无效")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        req.timeoutInterval = 60
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        let (data, resp) = try await URLSession.shared.data(for: req)
        guard let http = resp as? HTTPURLResponse, http.statusCode == 200 else {
            let msg = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines)
            throw RoomAPIError.message((msg?.isEmpty == false) ? msg! : "音频下载失败")
        }
        return data
    }

    static func addDirectURL(host: String, port: Int, key: String, directURL: String) async throws {
        guard let url = URL(string: "http://\(host):\(port)/api/direct") else {
            throw RoomAPIError.message("房间地址无效")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 45
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        req.httpBody = Data(directURL.utf8)
        let (data, resp) = try await URLSession.shared.data(for: req)
        guard let http = resp as? HTTPURLResponse, http.statusCode == 200 else {
            let msg = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines)
            throw RoomAPIError.message((msg?.isEmpty == false) ? msg! : "无法添加，请检查链接")
        }
    }
}

extension RoomAPI {
    static func uploadFile(
        host: String,
        port: Int,
        key: String,
        fileURL: URL,
        onProgress: @escaping @Sendable (Double) -> Void
    ) async throws {
        guard let endpoint = URL(string: "http://\(host):\(port)/api/upload") else {
            throw RoomAPIError.message("房间地址无效")
        }
        let accessing = fileURL.startAccessingSecurityScopedResource()
        defer { if accessing { fileURL.stopAccessingSecurityScopedResource() } }

        let attrs = try FileManager.default.attributesOfItem(atPath: fileURL.path)
        let size = (attrs[.size] as? NSNumber)?.int64Value ?? 0
        guard size > 0 else { throw RoomAPIError.message("文件为空，无法上传") }
        guard size <= maxUploadBytes else { throw RoomAPIError.message("单曲最大 64 MB") }

        let tempURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("sw-up-\(UUID().uuidString)")
        try FileManager.default.copyItem(at: fileURL, to: tempURL)
        defer { try? FileManager.default.removeItem(at: tempURL) }

        let rawName = String(fileURL.lastPathComponent.prefix(180))
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-_.!~*'()"))
        let encodedName = rawName.addingPercentEncoding(withAllowedCharacters: allowed) ?? "track"

        var req = URLRequest(url: endpoint)
        req.httpMethod = "POST"
        req.timeoutInterval = 180
        req.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        req.setValue(encodedName, forHTTPHeaderField: "X-Track-Name")
        req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")

        let delegate = UploadProgressDelegate(onProgress: onProgress)
        let (data, resp) = try await URLSession.shared.upload(for: req, fromFile: tempURL, delegate: delegate)
        guard let http = resp as? HTTPURLResponse, http.statusCode == 200 else {
            let msg = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines)
            throw RoomAPIError.message((msg?.isEmpty == false) ? msg! : "上传失败，请重试")
        }
        onProgress(1.0)
    }
}

private final class UploadProgressDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    private let onProgress: @Sendable (Double) -> Void

    init(onProgress: @escaping @Sendable (Double) -> Void) {
        self.onProgress = onProgress
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        didSendBodyData bytesSent: Int64,
        totalBytesSent: Int64,
        totalBytesExpectedToSend: Int64
    ) {
        guard totalBytesExpectedToSend > 0 else { return }
        let ratio = min(1.0, max(0.0, Double(totalBytesSent) / Double(totalBytesExpectedToSend)))
        onProgress(ratio)
    }
}
