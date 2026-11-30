// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation
import Testing
@testable import FlingKit

@Suite struct TVKeyboardTests {
    @Test func commandsCarryTheTextAsBase64AndHandBack() {
        let gboard = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
        let out = TVKeyboard.commands(text: "Привет", previous: gboard, enter: false)
        let lines = out.split(separator: "\n").map(String.init)
        #expect(lines == ["V \(gboard)", "S " + Data("Привет".utf8).base64EncodedString(), "X"])
        #expect(out.hasSuffix("\n"))
    }

    @Test func enterIsSentBeforeHandingBack() {
        let lines = TVKeyboard.commands(text: "a", previous: nil, enter: true).split(separator: "\n")
        #expect(lines.suffix(2) == ["E", "X"])
    }

    @Test func noReturnToOurselvesOrTheRemoteBridge() {
        for prev in [TVKeyboard.ime, "com.google.android.tv.remote.service/.Ime", ""] {
            let out = TVKeyboard.commands(text: "x", previous: prev, enter: false)
            #expect(!out.hasPrefix("V "))
        }
    }
}
