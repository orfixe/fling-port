// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Testing
import Foundation
@testable import FlingKit

/// Port: the volume sliders — a level asked from a slider is not put back by an older answer
/// of the TV, and one TV's volume is never shown (or walked) for the next TV chosen.
@MainActor
struct VolumeTests {

    private func makeState() -> AppState {
        let runner = SilentRunner()
        return AppState(catt: CattClient(executable: "/usr/bin/catt", runner: runner),
                        browsers: BrowserReader(runner: runner))
    }

    // MARK: - the Cast slider

    @Test func aReportedLevelWaitsWhileTheSliderSettles() {
        let asked = Date()
        // nothing was asked: what the device says is shown
        #expect(AppState.takesReportedVolume(40, shown: 70, askedAt: nil))
        // just asked for 70: an older 40 is not put back, the 70 itself is fine
        #expect(!AppState.takesReportedVolume(40, shown: 70, askedAt: asked, now: asked.addingTimeInterval(0.5)))
        #expect(AppState.takesReportedVolume(70, shown: 70, askedAt: asked, now: asked.addingTimeInterval(0.5)))
        // later the device has the last word (its own remote, a limit)
        #expect(AppState.takesReportedVolume(40, shown: 70, askedAt: asked,
                                             now: asked.addingTimeInterval(AppState.volumeSettle + 0.1)))
    }

    @Test func theSliderIsNotPutBackByAStatusReadBeforeTheTVTookTheLevel() {
        let state = makeState()
        state.apply(tab: nil, status: CastStatus(title: "X", elapsed: 1, duration: 60, volume: 40, muted: false))
        #expect(state.volume == 40)
        state.setVolume(70)
        state.apply(tab: nil, status: CastStatus(title: "X", elapsed: 2, duration: 60, volume: 40, muted: false))
        #expect(state.volume == 70)
        state.apply(tab: nil, status: CastStatus(title: "X", elapsed: 3, duration: 60, volume: 70, muted: false))
        #expect(state.volume == 70)
    }

    // MARK: - LG / Philips / Panasonic

    @Test func aTVsEchoOfAnOlderLevelIsNotShown() {
        let asked = Date()
        #expect(NetTVHub.takesReportedVolume(12, wanted: nil, askedAt: nil))
        #expect(!NetTVHub.takesReportedVolume(12, wanted: 30, askedAt: asked, now: asked.addingTimeInterval(0.3)))
        #expect(NetTVHub.takesReportedVolume(30, wanted: 30, askedAt: asked, now: asked.addingTimeInterval(0.3)))
        #expect(NetTVHub.takesReportedVolume(12, wanted: 30, askedAt: asked,
                                             now: asked.addingTimeInterval(NetTVHub.volumeSettle + 0.1)))
    }

    // MARK: - another TV

    @Test func anotherTVStartsWithoutTheLastOnesVolume() async {
        let state = makeState()
        await state.select(device: DeviceInfo(ip: "10.0.0.1", name: "Box", model: "Chromecast"))
        state.gotTVVolume(TVVolume(level: 8, max: 15, muted: false))
        state.setTVVolume(12)
        #expect(state.tvVolumeTarget == 12)

        await state.select(device: DeviceInfo(ip: "10.0.0.2", name: "Other", model: "Chromecast"))
        #expect(state.tvVolume == nil, "no slider with the other TV's level")
        #expect(state.tvVolumeTarget == nil)
        await state.flushTVVolume()                       // the walk stopped: it had no TV to walk
        #expect(state.tvVolumeTarget == nil)
    }

    @Test func theSameTVChosenAgainKeepsItsVolume() async {
        let state = makeState()
        let box = DeviceInfo(ip: "10.0.0.1", name: "Box", model: "Chromecast")
        await state.select(device: box)
        let v = TVVolume(level: 8, max: 15, muted: false)
        state.gotTVVolume(v)
        await state.select(device: box)
        #expect(state.tvVolume == v)
    }
}
