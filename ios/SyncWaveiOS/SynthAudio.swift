import Foundation

struct DecodedAudio: Sendable {
    let left: [Float]
    let right: [Float]
    let durationMs: Double
}

enum SynthAudio {
    static func generate(id: String) -> DecodedAudio {
        let rate = 24000
        let click = (id == "tick")
        let seconds = click ? 30 : 32
        var mono = [Float](repeating: 0, count: rate * seconds)
        let tau = 2.0 * Double.pi
        var seed: UInt32 = 7081

        func nextNoise() -> Double {
            seed = seed &* 1664525 &+ 1013904223
            return Double(seed) / 2147483648.0 - 1.0
        }

        func tone(_ time: Double, _ length: Double, _ hz: Double, _ volume: Double, _ decay: Double, _ kind: String) {
            let start = Int((time * Double(rate)).rounded())
            guard start >= 0, start < mono.count else { return }
            let n = min(mono.count - start, Int(floor(length * Double(rate))))
            guard n > 0 else { return }
            let w = tau * hz / Double(rate)
            let e = exp(-decay / Double(rate))
            let attack: Double = kind == "pad" ? 4200.0 : (kind == "pluck" ? 80.0 : 14.0)
            let tail = min(700.0, Double(n) / 4.0)
            var env = volume
            for i in 0..<n {
                let x = Double(i) * w
                let edge = min(Double(i) / attack, min(1.0, Double(n - i) / tail))
                let wave: Double
                switch kind {
                case "kick":
                    wave = sin(x + 5.8 * (1.0 - exp(-Double(i) / 550.0)))
                case "hat":
                    wave = nextNoise()
                case "pluck":
                    wave = 0.8 * sin(x) + 0.17 * sin(x * 2.0) + 0.03 * sin(x * 3.0)
                case "pad":
                    wave = (sin(x) + sin(x * 1.004)) * 0.5
                default:
                    wave = sin(x)
                }
                mono[start + i] += Float(env * edge * wave)
                env *= e
            }
        }

        if click {
            for i in 0..<30 {
                tone(Double(i) + 0.25, 0.075, i % 4 == 0 ? 1480.0 : 990.0, 0.48, 65.0, "sine")
            }
            return upsampleTo48kStereo(mono)
        }

        return renderDemo(mono: &mono, rate: rate, tone: tone)
    }
}

private extension SynthAudio {
    static func renderDemo(
        mono: inout [Float],
        rate: Int,
        tone: (Double, Double, Double, Double, Double, String) -> Void
    ) -> DecodedAudio {
        func hz(_ note: Int) -> Double {
            440.0 * pow(2.0, Double(note - 69) / 12.0)
        }
        let chords = [
            [50, 57, 60, 65, 69],
            [46, 53, 57, 62, 65],
            [41, 48, 55, 60, 64],
            [48, 55, 59, 62, 67]
        ]
        let line = [2, 4, 3, 1, 3, 2, 4, 3, 2, 4, 3, 1, 2, 3, 1, 2]
        let pluckSteps = [0, 3, 4, 6]

        for bar in 0..<16 {
            let chord = chords[bar % 4]
            let at = Double(bar) * 2.0
            for note in chord.dropFirst() {
                tone(at, 2.26, hz(note), 0.054, 0.53, "pad")
            }
            for step in 0..<8 {
                let t = at + Double(step) * 0.25
                if step == 0 || step == 4 || (bar >= 4 && step == 6) {
                    tone(t, 0.33, 56.0, 0.32, 13.0, "kick")
                    tone(t, 0.55, hz(chord[0] - 12), 0.18, 4.0, "sine")
                }
                if step % 2 == 1 {
                    tone(t, 0.055, 1.0, 0.085, 66.0, "hat")
                }
                if step % 4 == 2 && bar > 1 {
                    tone(t, 0.17, 1.0, 0.12, 30.0, "hat")
                }
                if let pos = pluckSteps.firstIndex(of: step) {
                    let idx = line[(bar % 4) * 4 + pos]
                    let octave = (bar >= 8 && bar < 12) ? 24 : 12
                    let pitch = hz(chord[idx] + octave)
                    tone(t, 0.64, pitch, 0.21, 5.4, "pluck")
                    tone(t + 0.375, 0.51, pitch, 0.055, 6.0, "pluck")
                }
            }
        }
        for i in 0..<rate {
            mono[mono.count - i - 1] *= Float(i) / Float(rate)
        }
        return upsampleTo48kStereo(mono)
    }

    static func upsampleTo48kStereo(_ mono: [Float]) -> DecodedAudio {
        let outCount = mono.count * 2
        var stereo = [Float](repeating: 0, count: outCount)
        for i in 0..<mono.count {
            let a = mono[i]
            let b = (i + 1 < mono.count) ? mono[i + 1] : a
            stereo[i * 2] = a
            stereo[i * 2 + 1] = (a + b) * 0.5
        }
        return DecodedAudio(left: stereo, right: stereo, durationMs: Double(outCount) / 48.0)
    }
}
