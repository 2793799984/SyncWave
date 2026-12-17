import Foundation
import os

final class ClockFilter: @unchecked Sendable {
    private struct Sample { let local, offset, rtt: Double }
    private var lock = os_unfair_lock()
    private var window: [Sample] = []
    private var anchorLocal = ClockFilter.monotonicMs()
    private var anchorOffset = 0.0
    private var skew = 0.0
    private var _rtt = 0.0
    private var _locked = false

    static func monotonicMs() -> Double {
        ProcessInfo.processInfo.systemUptime * 1000.0
    }

    var locked: Bool { os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }; return _locked }
    var rtt: Double { os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }; return _rtt }
    var skewPpm: Double { os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }; return skew * 1_000_000.0 }

    func reset(estimate: Double) {
        os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }
        window.removeAll(keepingCapacity: true)
        anchorLocal = Self.monotonicMs()
        anchorOffset = estimate
        skew = 0; _rtt = 0; _locked = false
    }

    func nowMs(_ localMs: Double = ClockFilter.monotonicMs()) -> Double {
        os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }
        return localMs + anchorOffset + (localMs - anchorLocal) * skew
    }

    func observe(t0: Double, s1: Double, s2: Double, t3: Double) {
        let delay = (t3 - t0) - (s2 - s1)
        guard delay.isFinite, delay >= -1.0, delay <= 600.0, s2 >= s1 else { return }
        let offset = ((s1 - t0) + (s2 - t3)) * 0.5
        let mid = (t0 + t3) * 0.5
        os_unfair_lock_lock(&lock); defer { os_unfair_lock_unlock(&lock) }
        if let last = window.last, mid - last.local > 15000 {
            window.removeAll(keepingCapacity: true); anchorLocal = mid; anchorOffset = offset; skew = 0; _locked = false
        }
        window.append(Sample(local: mid, offset: offset, rtt: max(0, delay)))
        while window.count > 48 || (window.first.map { mid - $0.local > 45000 } ?? false) { window.removeFirst() }
        let sorted = window.sorted { $0.rtt < $1.rtt }
        let keep = max(1, min(12, Int(ceil(Double(sorted.count) / 3.0))))
        let best = Array(sorted.prefix(keep))
        _rtt = median(best.map(\.rtt))
        let medOff = median(best.map(\.offset))
        let est = anchorOffset + (mid - anchorLocal) * skew
        let err = medOff - est
        if !_locked || abs(err) > 25.0 {
            anchorLocal = mid; anchorOffset = medOff; skew = 0
        } else {
            let alpha = window.count <= 8 ? 0.45 : 0.20
            anchorOffset = est + err * alpha; anchorLocal = mid
            if keep >= 6 { fitSkew(best) }
        }
        _locked = window.count >= 4
    }

    private func fitSkew(_ best: [Sample]) {
        let n = Double(best.count)
        let mx = best.reduce(0.0) { $0 + $1.local } / n
        let my = best.reduce(0.0) { $0 + $1.offset } / n
        var num = 0.0, den = 0.0
        for s in best { let dx = s.local - mx; num += dx * (s.offset - my); den += dx * dx }
        if den > 2_000_000.0 {
            let slope = max(-0.0005, min(0.0005, num / den))
            skew = skew * 0.75 + slope * 0.25
        }
    }

    private func median(_ arr: [Double]) -> Double {
        let s = arr.sorted(); let m = s.count / 2
        return s.count % 2 == 1 ? s[m] : (s[m - 1] + s[m]) * 0.5
    }
}
