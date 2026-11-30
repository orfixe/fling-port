// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Testing
import Foundation
@testable import FlingKit

/// Port: "Add TV by IP…" checks the address the way the PC does (IPv4 only).
struct NetTVAddTests {
    @Test func ipv4() {
        #expect(AppState.isIPv4("192.0.2.10"))
        #expect(AppState.isIPv4("0.0.0.0"))
        #expect(AppState.isIPv4("255.255.255.255"))
        #expect(!AppState.isIPv4("192.0.2.256"))
        #expect(!AppState.isIPv4("192.0.2"))
        #expect(!AppState.isIPv4("192.0.2.1.5"))
        #expect(!AppState.isIPv4("192..2.1"))
        #expect(!AppState.isIPv4("tv.local"))
        #expect(!AppState.isIPv4("192.0.2.1 "))
        #expect(!AppState.isIPv4("١٩٢.0.2.1"))          // Arabic-Indic digits are digits, not ASCII
    }

    @Test func nothingThereLine() {
        #expect(NetTVText.nothingAt("192.0.2.7").hasPrefix("No Samsung, LG, Roku, Philips or Panasonic answers at 192.0.2.7."))
    }

    @MainActor @Test func forgetDropsTheTV() {
        let d = UserDefaults(suiteName: "nettv-forget-\(UUID().uuidString)")!
        let hub = NetTVHub(defaults: d)
        hub.forget(ip: "192.0.2.20")                     // unknown: nothing happens
        #expect(hub.known.isEmpty)
    }
}
