// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// swift-testing (Xcode 16+). The Command Line Tools on macOS 27 ship neither XCTest nor the
// swift-testing macro plugin, so `swift test` needs full Xcode.
import Foundation
import Testing
@testable import FlingKit

/// No subprocesses: AppState is built without catt here.
private struct NoProcesses: ProcessRunning {
    func run(_ executable: String, _ args: [String], timeout: TimeInterval) throws -> ProcessResult {
        ProcessResult(exitCode: 0, stdout: "", stderr: "", timedOut: false)
    }
    func run(_ executable: String, _ args: [String]) throws -> String { "" }
}

@Suite struct TouchpadNavTests {
    @Test func test_small_drags_accumulate_before_a_step() {
        var nav = TouchpadNav()
        #expect(nav.drag(dx: 20, dy: 0) == [])
        #expect(nav.drag(dx: 20, dy: 0) == [ATVKeyCode.dpadRight])
    }

    @Test func test_dominant_axis_and_direction() {
        var nav = TouchpadNav()
        #expect(nav.drag(dx: 5, dy: -40) == [ATVKeyCode.dpadUp])
        nav.reset()
        #expect(nav.drag(dx: -40, dy: 10) == [ATVKeyCode.dpadLeft])
        nav.reset()
        #expect(nav.drag(dx: 0, dy: 70) == [ATVKeyCode.dpadDown, ATVKeyCode.dpadDown])
    }

    @Test func test_cross_axis_drift_is_dropped_after_a_step() {
        var nav = TouchpadNav()
        #expect(nav.drag(dx: 40, dy: 30) == [ATVKeyCode.dpadRight])
        #expect(nav.drag(dx: 0, dy: 10) == [])          // the 30 of drift is gone
    }

    @Test func test_a_huge_jump_is_capped() {
        var nav = TouchpadNav()
        #expect(nav.drag(dx: 1000, dy: 0).count == 4)
    }
}

@Suite struct FavoriteAppsTests {
    @Test func test_defaults_until_saved_then_per_tv() {
        let name = "fling-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        #expect(FavoriteApps.load(tv: "Living room", from: d) == FavoriteApps.defaults)
        let vlc = FavoriteApp(package: "org.videolan.vlc")
        FavoriteApps.save([vlc], tv: "Living room", to: d)
        #expect(FavoriteApps.load(tv: "Living room", from: d) == [vlc])
        #expect(FavoriteApps.load(tv: "Bedroom", from: d) == FavoriteApps.defaults)
        FavoriteApps.save(nil, tv: "Living room", to: d)
        #expect(FavoriteApps.load(tv: "Living room", from: d) == FavoriteApps.defaults)
    }

    @Test func test_package_app_launches_through_market_link() {
        let a = FavoriteApp(package: "org.videolan.vlc")
        #expect(a.link == "market://launch?id=org.videolan.vlc")
        #expect(a.name == "Vlc")
    }

    @Test func test_adding_skips_duplicates_and_respects_the_limit() {
        let yt = FavoriteApps.defaults[0]
        #expect(FavoriteApps.adding(yt, to: FavoriteApps.defaults) == nil)
        let full = (0..<FavoriteApps.maxCount).map { FavoriteApp(package: "com.example.app\($0)") }
        #expect(FavoriteApps.adding(FavoriteApp(package: "org.kodi.x"), to: full) == nil)
        #expect(FavoriteApps.adding(FavoriteApp(package: "org.kodi.x"), to: [yt])?.count == 2)
    }

    @Test func test_moving_swaps_neighbours_and_ignores_edges() {
        let apps = Array(FavoriteApps.defaults.prefix(3))
        #expect(FavoriteApps.moving(apps, at: 0, by: 1).map(\.id) == [apps[1].id, apps[0].id, apps[2].id])
        #expect(FavoriteApps.moving(apps, at: 0, by: -1) == apps)
        #expect(FavoriteApps.moving(apps, at: 2, by: 1) == apps)
    }

    @Test func test_package_names() {
        #expect(FavoriteApps.isPackageName("org.videolan.vlc"))
        #expect(!FavoriteApps.isPackageName("vlc"))
        #expect(!FavoriteApps.isPackageName("org.videolan.vlc; reboot"))
    }
}

@Suite struct SceneTests {
    @Test func test_scenes_round_trip_through_defaults() {
        let name = "fling-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        let sc = TVScene(name: "Movie night", tv: "Living room",
                         steps: [.wake, .app(FavoriteApps.defaults[0]), .volume(percent: 20), .key("home"),
                                 .wait(seconds: 3), .sleepTimer(minutes: 30), .off])
        SceneStore.save([sc], to: d)
        #expect(SceneStore.load(from: d) == [sc])
    }

    @Test func test_unique_names() {
        let others = [TVScene(name: "Movie night", steps: [.wake]), TVScene(name: "movie night 2", steps: [.wake])]
        #expect(SceneStore.uniqueName("Movie night", among: others) == "Movie night 3")
        #expect(SceneStore.uniqueName("  Morning ", among: others) == "Morning")
    }

    @Test func test_template_and_step_text() {
        let t = TVScene.template(app: FavoriteApps.defaults[0])
        #expect(t.steps == [.wake, .app(FavoriteApps.defaults[0]), .volume(percent: 20)])
        #expect(SceneStep.key("ok").parts.1 == "OK")
        #expect(SceneStep.wait(seconds: 5).parts.1 == "5 s")
    }

    @Test func test_scene_keys_and_digits() {
        #expect(TVKey.digit(0) == 7)
        #expect(TVKey.digit(9) == 16)
        #expect(Set(TVKey.sceneKeys.map(\.id)).count == TVKey.sceneKeys.count)
    }
}

@Suite struct WorkSceneTests {
    static let newSteps: [SceneStep] = [
        .castTab, .castClipboard, .cast(url: "https://example.com/watch?v=1"), .text("hello мир"),
        .screenshot, .live, .key("down", times: 3), .key("vol_up", times: 20),
    ]

    private func json(_ steps: [SceneStep]) throws -> NSArray {
        try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(steps)) as? NSArray)
    }

    @Test func test_ready_made_scenes_use_known_steps() throws {
        for app in [nil, FavoriteApps.defaults[0]] {
            let scenes = TVScene.readyMade(app: app)
            #expect(scenes.count == 6)
            #expect(Set(scenes.map(\.name)).count == scenes.count)
            for sc in scenes {
                #expect(!sc.name.isEmpty)
                #expect(!sc.steps.isEmpty)
                for st in sc.steps {
                    #expect(!st.label.isEmpty)
                    if case .key(let id, _) = st { #expect(TVKey.sceneKeys.contains { $0.id == id }) }
                    if case .cast(let url) = st { #expect(SceneStep.link(url) == url) }
                }
                let back = try JSONDecoder().decode(TVScene.self, from: JSONEncoder().encode(sc))
                #expect(back == sc)
            }
        }
        let check = TVScene.readyMade(app: FavoriteApps.defaults[0])[3].steps
        #expect(check == [.wake, .app(FavoriteApps.defaults[0]), .wait(seconds: 5), .screenshot])
        #expect(TVScene.readyMade(app: nil)[3].steps == [.wake, .wait(seconds: 5), .screenshot])
    }

    @Test func test_new_steps_round_trip() throws {
        for st in Self.newSteps {
            let data = try JSONEncoder().encode([st])
            #expect(try JSONDecoder().decode([SceneStep].self, from: data) == [st])
        }
        let name = "fling-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        let sc = TVScene(name: "Work", steps: Self.newSteps)
        SceneStore.save([sc], to: d)
        #expect(SceneStore.load(from: d) == [sc])
    }

    @Test func test_new_steps_are_stored_in_the_enum_shape() throws {
        let want = """
        [{"castTab":{}},{"castClipboard":{}},{"cast":{"url":"https://example.com/watch?v=1"}},
         {"text":{"_0":"hello мир"}},{"screenshot":{}},{"live":{}},
         {"key":{"_0":"down","times":3}},{"key":{"_0":"vol_up","times":20}}]
        """
        let wanted = try #require(JSONSerialization.jsonObject(with: Data(want.utf8)) as? NSArray)
        #expect(try json(Self.newSteps) == wanted)
    }

    /// What 0.10.0 and earlier wrote (Swift's synthesized Codable for the enum).
    static let oldScenes = """
    [{"id":"5F0B1C0E-3C1B-4B1E-9D55-0B3C0C2E7A11","name":"Movie night","tv":"Living room","steps":[
      {"wake":{}},
      {"app":{"_0":{"name":"YouTube","link":"https://www.youtube.com","package":"com.google.android.youtube.tv"}}},
      {"volume":{"percent":20}},{"key":{"_0":"home"}},{"wait":{"seconds":3}},
      {"sleepTimer":{"minutes":30}},{"off":{}}]},
     {"id":"5F0B1C0E-3C1B-4B1E-9D55-0B3C0C2E7A12","name":"Off","steps":[{"off":{}}]}]
    """

    static let oldSteps: [SceneStep] = [
        .wake,
        .app(FavoriteApp(name: "YouTube", link: "https://www.youtube.com", package: "com.google.android.youtube.tv")),
        .volume(percent: 20), .key("home"), .wait(seconds: 3), .sleepTimer(minutes: 30), .off,
    ]

    @Test func test_old_scenes_still_decode() throws {
        let scenes = try JSONDecoder().decode([TVScene].self, from: Data(Self.oldScenes.utf8))
        #expect(scenes.count == 2)
        #expect(scenes[0].id == UUID(uuidString: "5F0B1C0E-3C1B-4B1E-9D55-0B3C0C2E7A11"))
        #expect(scenes[0].name == "Movie night")
        #expect(scenes[0].tv == "Living room")
        #expect(scenes[0].steps == Self.oldSteps)
        #expect(scenes[1].tv == nil)
        #expect(scenes[1].steps == [.off])
    }

    @Test func test_old_steps_are_written_as_before() throws {
        let all = try #require(JSONSerialization.jsonObject(with: Data(Self.oldScenes.utf8)) as? [[String: Any]])
        let wanted = try #require(all[0]["steps"] as? NSArray)
        #expect(try json(Self.oldSteps) == wanted)
    }

    /// A scene saved by a newer version (a step this one doesn't know) between two readable ones.
    static let withNewerScene = """
    [{"id":"5F0B1C0E-3C1B-4B1E-9D55-0B3C0C2E7A21","name":"Morning","steps":[{"wake":{}}]},
     {"id":"5F0B1C0E-3C1B-4B1E-9D55-0B3C0C2E7A22","name":"Lights","steps":[{"wake":{}},{"lamp":{"level":40}}]},
     {"id":"5F0B1C0E-3C1B-4B1E-9D55-0B3C0C2E7A23","name":"Off","steps":[{"off":{}}]}]
    """

    @Test func test_one_unreadable_scene_does_not_hide_the_others() {
        let name = "fling-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        d.set(Data(Self.withNewerScene.utf8), forKey: SceneStore.defaultsKey)
        let scenes = SceneStore.load(from: d)
        #expect(scenes.map(\.name) == ["Morning", "Off"])
        #expect(scenes.first?.steps == [.wake])
        #expect(scenes.last?.id == UUID(uuidString: "5F0B1C0E-3C1B-4B1E-9D55-0B3C0C2E7A23"))
    }

    @Test func test_saving_keeps_the_unreadable_scene_in_storage() throws {
        let name = "fling-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        d.set(Data(Self.withNewerScene.utf8), forKey: SceneStore.defaultsKey)
        var scenes = SceneStore.load(from: d)
        try #require(scenes.count == 2)
        scenes.removeFirst()
        scenes.append(TVScene(name: "Work", steps: [.castTab]))
        SceneStore.save(scenes, to: d)
        SceneStore.save(scenes, to: d)          // kept once, however often the list is saved

        #expect(SceneStore.load(from: d) == scenes)
        let data = try #require(d.data(forKey: SceneStore.defaultsKey))
        let stored = try #require(JSONSerialization.jsonObject(with: data) as? [NSDictionary])
        #expect(stored.compactMap { $0["name"] as? String } == ["Off", "Work", "Lights"])
        let was = try #require(JSONSerialization.jsonObject(with: Data(Self.withNewerScene.utf8)) as? [NSDictionary])
        #expect(stored.last == was[1], "as it was stored")
    }

    @Test func test_stored_data_that_is_not_a_list_loads_as_no_scenes() {
        let name = "fling-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        d.set(Data("{broken".utf8), forKey: SceneStore.defaultsKey)
        #expect(SceneStore.load(from: d).isEmpty)
        let sc = TVScene(name: "Off", steps: [.off])
        SceneStore.save([sc], to: d)
        #expect(SceneStore.load(from: d) == [sc])
    }

    @Test func test_unknown_step_is_refused() {
        #expect(throws: (any Error).self) {
            _ = try JSONDecoder().decode([SceneStep].self, from: Data(#"[{"run":{"_0":"rm"}}]"#.utf8))
        }
    }

    @Test func test_presses_are_clamped() throws {
        #expect(SceneStep.presses(0) == 1)
        #expect(SceneStep.presses(-5) == 1)
        #expect(SceneStep.presses(7) == 7)
        #expect(SceneStep.presses(99) == 20)
        let many = try JSONDecoder().decode([SceneStep].self, from: Data(#"[{"key":{"_0":"down","times":99}}]"#.utf8))
        #expect(many == [.key("down", times: 20)])
        let none = try JSONDecoder().decode([SceneStep].self, from: Data(#"[{"key":{"_0":"down","times":0}}]"#.utf8))
        #expect(none == [.key("down", times: 1)])
        #expect(SceneStep.key("down", times: 3).label == "Button: Down ×3")
        #expect(SceneStep.key("down", times: 50).label == "Button: Down ×20")
        #expect(SceneStep.key("home").label == "Button: Home")
        #expect(SceneStep.key("down") == SceneStep.key("down", times: 1))
    }

    @Test func test_link_validation() {
        #expect(SceneStep.link("https://example.com/a?b=1") == "https://example.com/a?b=1")
        #expect(SceneStep.link("  http://example.com \n") == "http://example.com")
        #expect(SceneStep.link("") == nil)
        #expect(SceneStep.link("example.com") == nil)
        #expect(SceneStep.link("ftp://example.com/a.mp4") == nil)
        #expect(SceneStep.link("file:///etc/passwd") == nil)
        #expect(SceneStep.link("javascript:alert(1)") == nil)
        #expect(SceneStep.link("https://") == nil)
        #expect(SceneStep.link("https://example.com/a b") == nil)
        #expect(SceneStep.link("https://example.com/\u{0}") == nil)
        let fits = "https://example.com/" + String(repeating: "a", count: SceneStep.maxLink - 20)
        #expect(SceneStep.link(fits) == fits)
        #expect(!SceneStep.linkTooLong(fits))
        #expect(SceneStep.link(fits + "a") == nil, "a cut link doesn't open")
        #expect(SceneStep.linkTooLong(fits + "a"))
        #expect(!SceneStep.linkTooLong("  " + fits + "\n"))
        #expect(SceneStep.typed(String(repeating: "я", count: 900)).count == SceneStep.maxText)
    }

    @Test func test_scene_keys_have_android_codes() {
        let android: [String: Int32] = [
            "home": 3, "back": 4, "ok": 23, "up": 19, "down": 20, "left": 21, "right": 22,
            "play_pause": 85, "stop": 86, "next": 87, "prev": 88, "vol_up": 24, "vol_down": 25, "mute": 164,
            "captions": 175, "info": 165, "input": 178, "settings": 176,
        ]
        #expect(Dictionary(uniqueKeysWithValues: TVKey.sceneKeys.map { ($0.id, $0.code) }) == android)
        #expect(TVKey.repeatable.isSubset(of: Set(TVKey.sceneKeys.map(\.id))))
    }
}

@Suite struct SleepTimerMathTests {
    @Test func test_minutes_left_rounds_up_and_never_shows_zero() {
        let now = Date()
        #expect(SleepTimerMath.minutesLeft(until: now.addingTimeInterval(25 * 60), now: now) == 25)
        #expect(SleepTimerMath.minutesLeft(until: now.addingTimeInterval(24 * 60 + 1), now: now) == 25)
        #expect(SleepTimerMath.minutesLeft(until: now.addingTimeInterval(5), now: now) == 1)
        #expect(SleepTimerMath.minutesLeft(until: now.addingTimeInterval(-5), now: now) == 1)
    }
}

@MainActor @Suite struct RemoteExtrasControllerTests {
    @Test func test_sleep_timer_sets_and_cancels() {
        let state = AppState(catt: nil, browsers: BrowserReader(runner: NoProcesses()))
        let name = "fling-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        let c = RemoteExtrasController(state: state, store: d)
        c.setSleep(minutes: 30)
        #expect(c.sleepMinutesLeft == 30)
        c.setSleep(minutes: nil)
        #expect(c.sleepDeadline == nil)
    }

    @Test func test_scene_calls_the_apps_actions_in_order() async {
        let state = AppState(catt: nil, browsers: BrowserReader(runner: NoProcesses()))
        let name = "fling-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        let c = RemoteExtrasController(state: state, store: d)
        var calls: [String] = []
        c.sceneActions.castTab = { calls.append("tab") }
        c.sceneActions.castClipboard = { calls.append("clipboard") }
        c.sceneActions.castLink = { calls.append("link " + $0) }
        c.sceneActions.screenshot = { calls.append("screenshot") }
        c.sceneActions.openLive = { calls.append("live") }
        c.run(TVScene(name: "Work", steps: [
            .cast(url: "ftp://example.com/a"), .screenshot, .live, .castTab, .castClipboard,
            .cast(url: "https://example.com/a"),
        ]))
        #expect(c.runningScene == "Work")
        for _ in 0..<200 where c.runningScene != nil { try? await Task.sleep(nanoseconds: 100_000_000) }
        #expect(c.runningScene == nil)
        #expect(calls == ["screenshot", "live", "tab", "clipboard", "link https://example.com/a"])
        #expect(state.lastError?.contains("http://") == true)
    }

    @Test func test_turning_off_unpaired_tv_explains_why() async {
        let state = AppState(catt: nil, browsers: BrowserReader(runner: NoProcesses()))
        let name = "fling-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        defer { d.removePersistentDomain(forName: name) }
        let c = RemoteExtrasController(state: state, store: d)
        let ok = await c.turnOff()
        #expect(!ok)
        #expect(state.lastError != nil)
    }
}
