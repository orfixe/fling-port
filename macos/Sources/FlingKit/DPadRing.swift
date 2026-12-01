// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation
import CoreGraphics

/// Port (desktop `DPadRing._sector`): the whole quarter of the remote's ring is its arrow key.
public enum DPadRing {
    /// The arrow under a point of the ring (origin top-left); nil outside the disc or on OK.
    public static func arrow(at point: CGPoint, diameter: CGFloat, okRadius: CGFloat) -> Int32? {
        let c = diameter / 2
        let dx = point.x - c, dy = point.y - c
        let d2 = dx * dx + dy * dy
        guard d2 <= c * c, d2 >= okRadius * okRadius else { return nil }
        if abs(dx) > abs(dy) { return dx > 0 ? ATVKeyCode.dpadRight : ATVKeyCode.dpadLeft }
        return dy > 0 ? ATVKeyCode.dpadDown : ATVKeyCode.dpadUp
    }
}
