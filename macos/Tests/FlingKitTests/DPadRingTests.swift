// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Testing
import Foundation
import CoreGraphics
@testable import FlingKit

struct DPadRingTests {
    private func arrow(_ x: CGFloat, _ y: CGFloat) -> Int32? {
        DPadRing.arrow(at: CGPoint(x: x, y: y), diameter: 100, okRadius: 20)
    }

    @Test func quartersAreArrows() {
        #expect(arrow(50, 5) == ATVKeyCode.dpadUp)
        #expect(arrow(50, 95) == ATVKeyCode.dpadDown)
        #expect(arrow(5, 50) == ATVKeyCode.dpadLeft)
        #expect(arrow(95, 50) == ATVKeyCode.dpadRight)
        #expect(arrow(70, 20) == ATVKeyCode.dpadUp)
        #expect(arrow(80, 60) == ATVKeyCode.dpadRight)
    }

    @Test func okAndOutsideAreNotArrows() {
        #expect(arrow(50, 50) == nil)
        #expect(arrow(60, 55) == nil)
        #expect(arrow(2, 2) == nil)
        #expect(arrow(120, 50) == nil)
    }
}
