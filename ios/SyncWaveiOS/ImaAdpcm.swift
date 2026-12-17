import Foundation

enum ImaAdpcm {
    private static let stepTable: [Int] = [
        7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,50,55,60,66,73,80,88,97,107,118,
        130,143,157,173,190,209,230,253,279,307,337,371,408,449,494,544,598,658,724,796,876,963,
        1060,1166,1282,1411,1552,1707,1878,2066,2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,
        5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,15289,16818,18500,20350,22385,24623,
        27086,29794,32767
    ]
    private static let idxTable: [Int] = [-1,-1,-1,-1,2,4,6,8,-1,-1,-1,-1,2,4,6,8]

    static func decodeStereo(data: Data, offset: Int, frames: Int) -> ([Float], [Float]) {
        var left = [Float](repeating: 0, count: frames)
        var right = [Float](repeating: 0, count: frames)
        guard data.count >= offset + 8 + frames else { return (left, right) }
        var lp = Int(Int16(bitPattern: UInt16(data[offset]) | (UInt16(data[offset + 1]) << 8)))
        var li = min(88, max(0, Int(data[offset + 2])))
        var rp = Int(Int16(bitPattern: UInt16(data[offset + 4]) | (UInt16(data[offset + 5]) << 8)))
        var ri = min(88, max(0, Int(data[offset + 6])))
        for i in 0..<frames {
            let b = Int(data[offset + 8 + i])
            let nl = b & 15, nr = (b >> 4) & 15
            lp = clamp16(lp + stepDelta(stepTable[li], nl)); li = min(88, max(0, li + idxTable[nl]))
            rp = clamp16(rp + stepDelta(stepTable[ri], nr)); ri = min(88, max(0, ri + idxTable[nr]))
            left[i] = Float(lp) / 32768.0
            right[i] = Float(rp) / 32768.0
        }
        return (left, right)
    }

    private static func stepDelta(_ step: Int, _ code: Int) -> Int {
        var d = step >> 3
        if (code & 4) != 0 { d += step }
        if (code & 2) != 0 { d += step >> 1 }
        if (code & 1) != 0 { d += step >> 2 }
        return (code & 8) != 0 ? -d : d
    }

    private static func clamp16(_ v: Int) -> Int { min(32767, max(-32768, v)) }
}
