import Foundation
import MediaPlayer
import UIKit

@MainActor
final class NowPlayingController {
    var onPlay: (() -> Void)?
    var onPause: (() -> Void)?
    var onToggle: (() -> Void)?
    var onNext: (() -> Void)?
    var onPrevious: (() -> Void)?
    var onSeek: ((Double) -> Void)?

    private var registered = false
    private var lastArtId = ""
    private var cachedArtwork: MPMediaItemArtwork?

    func setupIfNeeded() {
        guard !registered else { return }
        registered = true
        let cc = MPRemoteCommandCenter.shared()
        cc.playCommand.isEnabled = true
        cc.playCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onPlay?() }
            return .success
        }
        cc.pauseCommand.isEnabled = true
        cc.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onPause?() }
            return .success
        }
        cc.togglePlayPauseCommand.isEnabled = true
        cc.togglePlayPauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onToggle?() }
            return .success
        }
        cc.nextTrackCommand.isEnabled = true
        cc.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onNext?() }
            return .success
        }
        cc.previousTrackCommand.isEnabled = true
        cc.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.onPrevious?() }
            return .success
        }
        cc.changePlaybackPositionCommand.isEnabled = true
        cc.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let posEvent = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            let ms = posEvent.positionTime * 1000.0
            Task { @MainActor in self?.onSeek?(ms) }
            return .success
        }
    }

    func update(state: RoomState, elapsedMs: Double) {
        setupIfNeeded()
        let title = state.live ? "Android 实时转播" : state.track.displayName
        let album = state.live ? "来自建房手机" : state.track.source
        let artId = state.live ? "live" : state.track.id
        if lastArtId != artId {
            lastArtId = artId
            let img = CoverArtRenderer.image(for: artId, size: 360)
            cachedArtwork = MPMediaItemArtwork(boundsSize: img.size) { _ in img }
        }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: title,
            MPMediaItemPropertyArtist: "SyncWave",
            MPMediaItemPropertyAlbumTitle: album,
            MPNowPlayingInfoPropertyIsLiveStream: state.live,
            MPNowPlayingInfoPropertyPlaybackRate: (state.live || state.mode == "playing") ? 1.0 : 0.0
        ]
        if !state.live, state.track.ms > 0 {
            info[MPMediaItemPropertyPlaybackDuration] = state.track.ms / 1000.0
            info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = max(0, elapsedMs / 1000.0)
        }
        if let artwork = cachedArtwork {
            info[MPMediaItemPropertyArtwork] = artwork
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info

        let cc = MPRemoteCommandCenter.shared()
        let allowTrackNav = state.live ? state.canControl : !state.queue.isEmpty
        cc.nextTrackCommand.isEnabled = allowTrackNav
        cc.previousTrackCommand.isEnabled = allowTrackNav
        cc.changePlaybackPositionCommand.isEnabled = !state.live && state.track.ms > 0
    }

    func clear() {
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }
}
