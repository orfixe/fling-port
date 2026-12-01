// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation

/// Port: the text side of the network remotes of TVs that are neither Android TV nor Samsung —
/// LG webOS (SSAP), Roku (ECP), Philips (JointSpace), Panasonic Viera (UPnP SOAP). The same
/// requests as desktop/fling_nettv.py and android NetTvProto / WebOsProto; nothing here touches
/// the network, so macos/Tests checks it without a TV.
public enum NetTVKind: String, Codable, CaseIterable, Sendable {
    case webos, roku, philips, viera

    /// The maker, for the chooser ("Living room — LG").
    public var maker: String {
        switch self {
        case .webos: return "LG"
        case .roku: return "Roku"
        case .philips: return "Philips"
        case .viera: return "Panasonic"
        }
    }

    /// The status line while the remote works.
    public var label: String {
        switch self {
        case .webos: return "LG · webOS"
        case .roku: return "Roku"
        case .philips: return "Philips · JointSpace"
        case .viera: return "Panasonic · Viera"
        }
    }

    public var ports: [Int] {
        switch self {
        case .webos: return [3001, 3000]
        case .roku: return [8060]
        case .philips: return [1925]
        case .viera: return [55000]
        }
    }

    public var searchTargets: [String] {
        switch self {
        case .webos: return [NetTVProto.webosST, NetTVProto.rendererST]
        case .roku: return [NetTVProto.rokuST]
        case .philips: return [NetTVProto.rendererST, "urn:schemas-upnp-org:device:Basic:1"]
        case .viera: return [NetTVProto.vieraNRC]
        }
    }
}

public enum NetTVProto {

    // MARK: - small things

    /// Percent-encoding as URLEncoder does it, with %20 for a space.
    public static func enc(_ s: String) -> String {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-_.*")
        allowed = allowed.intersection(CharacterSet(charactersIn: "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_.*"))
        return s.addingPercentEncoding(withAllowedCharacters: allowed) ?? ""
    }

    public static func esc(_ s: String) -> String {
        s.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;").replacingOccurrences(of: "\"", with: "&quot;")
    }

    static func unescape(_ s: String) -> String {
        s.replacingOccurrences(of: "&lt;", with: "<").replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"").replacingOccurrences(of: "&apos;", with: "'")
            .replacingOccurrences(of: "&amp;", with: "&")
    }

    /// The text of the first <tag> (attributes allowed), entities undone; "" when absent.
    public static func xml(_ xml: String?, _ tag: String) -> String {
        guard let xml else { return "" }
        let t = NSRegularExpression.escapedPattern(for: tag)
        guard let re = try? NSRegularExpression(pattern: "<\(t)(?:\\s[^>]*)?>([^<]*)</\(t)>"),
              let m = re.firstMatch(in: xml, range: NSRange(xml.startIndex..., in: xml)),
              let r = Range(m.range(at: 1), in: xml) else { return "" }
        return unescape(String(xml[r]).trimmingCharacters(in: .whitespacesAndNewlines))
    }

    static func first(_ pattern: String, in s: String, group: Int = 1) -> String? {
        guard let re = try? NSRegularExpression(pattern: pattern),
              let m = re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)),
              let r = Range(m.range(at: group), in: s) else { return nil }
        return String(s[r])
    }

    static func matches(_ s: String, _ pattern: String) -> Bool {
        s.range(of: "^(?:\(pattern))$", options: .regularExpression) != nil
    }

    static func digit(_ code: Int32) -> String? { (7...16).contains(code) ? String(code - 7) : nil }

    public static func youtubeID(_ link: String) -> String? {
        first("(?:v=|youtu\\.be/|shorts/|embed/|live/)([A-Za-z0-9_-]{6,})", in: link)
    }

    // MARK: - JSON (JSONSerialization; objects as [String: Any])

    public static func json(_ text: String?) -> Any? {
        guard let data = text?.data(using: .utf8) else { return nil }
        return try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])
    }

    public static func jsonText(_ obj: Any) -> String {
        guard JSONSerialization.isValidJSONObject(obj),
              let d = try? JSONSerialization.data(withJSONObject: obj, options: [.sortedKeys, .withoutEscapingSlashes])
        else { return "{}" }
        return String(decoding: d, as: UTF8.self)
    }

    static func str(_ m: [String: Any], _ k: String) -> String {
        switch m[k] {
        case let s as String: return s
        case let n as NSNumber: return n.stringValue
        default: return ""
        }
    }

    static func num(_ m: [String: Any], _ k: String, _ def: Int) -> Int {
        switch m[k] {
        case let n as NSNumber: return n.intValue
        case let s as String: return Int(s) ?? def
        default: return def
        }
    }

    static func bool(_ m: [String: Any], _ k: String) -> Bool {
        switch m[k] {
        case let n as NSNumber: return n.boolValue
        case let s as String: return s == "true"
        default: return false
        }
    }

    static func obj(_ o: Any?) -> [String: Any] { o as? [String: Any] ?? [:] }

    /// A MAC in lower case with colons, or nil when the text isn't one.
    public static func mac(_ s: String) -> String? {
        guard matches(s, "[0-9a-fA-F:\\-. ]+") else { return nil }
        let hex = s.filter(\.isHexDigit).lowercased()
        guard hex.count == 12, hex != "000000000000" else { return nil }
        var out: [String] = []
        var i = hex.startIndex
        while i < hex.endIndex { let j = hex.index(i, offsetBy: 2); out.append(String(hex[i..<j])); i = j }
        return out.joined(separator: ":")
    }

    // MARK: - SSDP

    public static let rendererST = "urn:schemas-upnp-org:device:MediaRenderer:1"

    /// A header of an SSDP or HTTP answer (any letter case), or nil.
    public static func header(_ response: String, _ name: String) -> String? {
        for line in response.components(separatedBy: "\n") {
            guard let c = line.firstIndex(of: ":") else { continue }
            if line[..<c].trimmingCharacters(in: .whitespaces).caseInsensitiveCompare(name) == .orderedSame {
                return line[line.index(after: c)...].trimmingCharacters(in: .whitespacesAndNewlines)
            }
        }
        return nil
    }

    // MARK: - LG webOS (SSAP)

    public static let webosST = "urn:lge-com:service:webos-second-screen:1"
    public static let uriPointer = "ssap://com.webos.service.networkinput/getPointerInputSocket"
    public static let uriVolume = "ssap://audio/getVolume"
    public static let uriSetVolume = "ssap://audio/setVolume"
    public static let uriOff = "ssap://system/turnOff"
    public static let uriApps = "ssap://com.webos.applicationManager/listLaunchPoints"
    public static let uriLaunch = "ssap://system.launcher/launch"
    public static let uriOpen = "ssap://system.launcher/open"
    public static let uriMedia = "ssap://media.viewer/open"
    public static let uriText = "ssap://com.webos.service.ime/insertText"
    public static let uriDelete = "ssap://com.webos.service.ime/deleteCharacters"
    public static let uriEnter = "ssap://com.webos.service.ime/sendEnterKey"
    public static let uriNet = "ssap://com.webos.service.connectionmanager/getinfo"
    public static let uriSystem = "ssap://system/getSystemInfo"
    public static let webosYouTube = "youtube.leanback.v4"

    /// What Flingport asks the TV to allow (the TV shows one question for all of it).
    public static let permissions = [
        "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_POWER",
        "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_MEDIA_RECORDING",
        "CONTROL_INPUT_TEXT", "CONTROL_INPUT_TV", "CONTROL_MOUSE_AND_KEYBOARD", "READ_CURRENT_CHANNEL",
        "READ_INPUT_DEVICE_LIST", "READ_INSTALLED_APPS", "READ_NETWORK_STATE", "READ_RUNNING_APPS",
        "READ_TV_CHANNEL_LIST", "WRITE_NOTIFICATION_TOAST"]

    /// The first message: with the key the TV gave before it answers at once, without it it asks.
    public static func webosRegister(id: String, clientKey: String?) -> String {
        var p: [String: Any] = ["forcePairing": false, "pairingType": "PROMPT",
                                "manifest": ["manifestVersion": 1, "permissions": permissions]]
        if let clientKey, !clientKey.isEmpty { p["client-key"] = clientKey }
        return jsonText(["type": "register", "id": id, "payload": p])
    }

    public static func webosRequest(id: String, uri: String, payload: [String: Any]? = nil) -> String {
        var m: [String: Any] = ["type": "request", "id": id, "uri": uri]
        if let payload, !payload.isEmpty { m["payload"] = payload }
        return jsonText(m)
    }

    public static func webosSubscribe(id: String, uri: String) -> String {
        jsonText(["type": "subscribe", "id": id, "uri": uri])
    }

    public static func webosButton(_ name: String) -> String { "type:button\nname:\(name)\n\n" }

    /// Android key code → the TV's button; nil when it has none (power, the keyboard's Enter and
    /// Delete, play/pause go another way).
    public static func webosButton(for code: Int32) -> String? {
        switch code {
        case 19: return "UP"
        case 20: return "DOWN"
        case 21: return "LEFT"
        case 22: return "RIGHT"
        case 23: return "ENTER"
        case 4: return "BACK"
        case 3: return "HOME"
        case 82, 176: return "MENU"
        case 111: return "EXIT"
        case 24: return "VOLUMEUP"
        case 25: return "VOLUMEDOWN"
        case 164: return "MUTE"
        case 166: return "CHANNELUP"
        case 167: return "CHANNELDOWN"
        case 126: return "PLAY"
        case 127: return "PAUSE"
        case 86: return "STOP"
        case 89, 88: return "REWIND"
        case 90, 87: return "FASTFORWARD"
        case 165: return "INFO"
        case 172: return "GUIDE"
        case 175: return "CC"
        case 178: return "INPUT_HUB"
        case 84: return "SEARCH"
        case 183: return "RED"
        case 184: return "GREEN"
        case 185: return "YELLOW"
        case 186: return "BLUE"
        default: return digit(code)
        }
    }

    public struct WebOSMessage {
        public var type = "", id = "", error = ""
        public var payload: [String: Any] = [:]
    }

    public static func webosParse(_ text: String) -> WebOSMessage? {
        guard let m = json(text) as? [String: Any] else { return nil }
        let r = WebOSMessage(type: str(m, "type"), id: str(m, "id"), error: str(m, "error"), payload: obj(m["payload"]))
        return r.type.isEmpty ? nil : r
    }

    public static func webosClientKey(_ m: WebOSMessage) -> String { str(m.payload, "client-key") }

    /// What an LG's client key is kept under: the TV's own id first — it stays when the router
    /// hands out a new address — then the address. Not the MAC: it is only what the TV says
    /// about itself after it is let in, and a TV naming another TV's MAC must not be sent
    /// that TV's key.
    public static func webosKeyIDs(_ tv: NetTV) -> [String] {
        var out: [String] = []
        for id in [tv.uuid, tv.ip] where !id.isEmpty && !out.contains(id) { out.append(id) }
        return out
    }

    /// The key this TV handed out before, under whichever of its ids it was kept.
    public static func webosKey(_ all: [String: String], for tv: NetTV) -> String? {
        webosKeyIDs(tv).lazy.compactMap { all[$0] }.first { !$0.isEmpty }
    }

    /// `all` with `key` under every id of the TV: the key the TV itself has just handed out.
    public static func webosKeys(_ all: [String: String], adding key: String, for tv: NetTV) -> [String: String] {
        var out = all
        for id in webosKeyIDs(tv) { out[id] = key }
        return out
    }

    /// `all` with the TV's key also under the ids that have none yet (an id a search has just
    /// found for a TV added by IP). Never over a key already there.
    public static func webosKeys(_ all: [String: String], fillingFor tv: NetTV) -> [String: String] {
        guard let key = webosKey(all, for: tv) else { return all }
        var out = all
        for id in webosKeyIDs(tv) where (out[id] ?? "").isEmpty { out[id] = key }
        return out
    }
    public static func webosPrompting(_ m: WebOSMessage) -> Bool { m.type == "response" && !str(m.payload, "pairingType").isEmpty }
    public static func webosDenied(_ m: WebOSMessage) -> Bool {
        m.type == "error" && m.error.trimmingCharacters(in: .whitespaces).hasPrefix("403")
    }

    /// (level 0–100, muted) from getVolume in either shape TVs send; nil without a level.
    public static func webosVolume(_ m: WebOSMessage) -> (Int, Bool)? {
        let vs = obj(m.payload["volumeStatus"])
        let v = vs.isEmpty ? num(m.payload, "volume", -1) : num(vs, "volume", -1)
        let mute = vs.isEmpty ? (bool(m.payload, "muted") || bool(m.payload, "mute")) : bool(vs, "muteStatus")
        return v < 0 ? nil : (min(100, v), mute)
    }

    /// The home-screen apps: (title, id, icon URL or ""), in the TV's order.
    public static func webosLaunchPoints(_ m: WebOSMessage) -> [NetTVApp] {
        guard let list = m.payload["launchPoints"] as? [Any] else { return [] }
        var out: [NetTVApp] = []
        for o in list {
            let a = obj(o)
            let id = str(a, "id"), title = str(a, "title").trimmingCharacters(in: .whitespaces)
            guard !id.isEmpty, !title.isEmpty, matches(id, "[A-Za-z0-9][\\w.\\-]{0,120}"),
                  !out.contains(where: { $0.id == id }) else { continue }
            var icon = str(a, "icon")
            if icon.isEmpty { icon = str(a, "largeIcon") }
            out.append(NetTVApp(name: title, id: id, icon: matches(icon, "(?i)https?://.+") ? icon : ""))
            if out.count >= 200 { break }
        }
        return out
    }

    /// The TV's network cards (for Wake-on-LAN); the cable first.
    public static func webosMACs(_ m: WebOSMessage) -> [String] {
        var out: [String] = []
        for s in [str(obj(m.payload["wiredInfo"]), "macAddress"), str(obj(m.payload["wifiInfo"]), "macAddress"),
                  str(m.payload, "device_id")] {
            if let mac = mac(s), !out.contains(mac) { out.append(mac) }
        }
        return out
    }

    /// (tls, port, path) of the socket the TV named for keys; nil when it is no such address.
    public static func webosSocket(_ path: String?) -> (tls: Bool, port: Int, path: String)? {
        guard let p = path?.trimmingCharacters(in: .whitespaces),
              let re = try? NSRegularExpression(pattern: "^(wss?)://(?:\\[[^\\]/]+\\]|[^/:\\s]+)(?::(\\d{1,5}))?(/[\\x21-\\x7e]*)?$"),
              let m = re.firstMatch(in: p, range: NSRange(p.startIndex..., in: p)),
              let s = Range(m.range(at: 1), in: p) else { return nil }
        let tls = p[s] == "wss"
        var port = tls ? 443 : 80
        if let r = Range(m.range(at: 2), in: p) { port = Int(p[r]) ?? 0 }
        guard (1...65535).contains(port) else { return nil }
        let rest = Range(m.range(at: 3), in: p).map { String(p[$0]) } ?? "/"
        return (tls, port, rest)
    }

    private static let webosApps: [(String, String, String)] = [
        ("netflix", "netflix", "netflix"), ("primevideo", "amazon", "amazon"), ("amazon", "amazon", "amazon"),
        ("disney", "disney", "com.disney.disneyplus-prod"), ("spotify", "spotify", "spotify-beehive"),
        ("plex", "plex", "cdp-30")]

    private static func idWith(_ word: String, _ usual: String, _ apps: [NetTVApp]) -> String {
        if apps.contains(where: { $0.id == usual }) { return usual }
        return apps.first { $0.id.lowercased().contains(word) }?.id ?? usual
    }

    /// A tile's id or link, or a web page → (uri, payload); nil when the TV has no such app.
    public static func webosLaunch(_ link: String, apps: [NetTVApp]) -> (String, [String: Any])? {
        let link = link.trimmingCharacters(in: .whitespaces)
        guard !link.isEmpty else { return nil }
        if apps.contains(where: { $0.id == link }) { return (uriLaunch, ["id": link]) }
        let s = link.lowercased()
        if s.contains("youtube") || s.contains("youtu.be") {
            var p: [String: Any] = ["id": idWith("youtube", webosYouTube, apps)]
            if let v = youtubeID(link) {
                p["contentId"] = "v=\(v)"
                p["params"] = ["contentTarget": "https://www.youtube.com/tv?v=\(v)"]
            }
            return (uriLaunch, p)
        }
        for (word, inId, usual) in webosApps where s.contains(word) { return (uriLaunch, ["id": idWith(inId, usual, apps)]) }
        if s.hasPrefix("http://") || s.hasPrefix("https://") { return (uriOpen, ["target": link]) }
        if apps.isEmpty, matches(link, "[A-Za-z0-9][\\w.\\-]{0,120}") { return (uriLaunch, ["id": link]) }
        return nil
    }

    public static func webosMedia(url: String, title: String, mime: String) -> [String: Any] {
        ["target": url, "title": title, "description": "", "mimeType": mime.isEmpty ? "video/mp4" : mime,
         "iconSrc": "", "loop": false]
    }

    /// (name, model, uuid) from the UPnP description; nil when it isn't LG's (unless SSDP said webOS).
    public static func webosDescribe(_ xmlText: String, saidWebOS: Bool) -> (String, String, String)? {
        let maker = xml(xmlText, "manufacturer").lowercased()
        let lg = maker.hasPrefix("lg") || maker.contains("lg electronics") || maker.contains("lge")
        guard lg || saidWebOS else { return nil }
        let name = xml(xmlText, "friendlyName")
        var model = xml(xmlText, "modelNumber")
        if model.isEmpty { model = xml(xmlText, "modelName") }
        var uuid = xml(xmlText, "UDN")
        if uuid.hasPrefix("uuid:") { uuid.removeFirst(5) }
        return (name.isEmpty ? "LG webOS TV" : name, model, uuid)
    }

    public static func saysWebOS(_ ssdp: String) -> Bool {
        let s = ssdp.lowercased()
        return s.contains("webos") || s.contains("urn:lge-com:")
    }

    // MARK: - Roku (External Control Protocol, HTTP :8060)

    public static let rokuST = "roku:ecp"
    public static let rokuPlayer = "15985"

    public static func rokuKey(_ code: Int32) -> String? {
        switch code {
        case 19: return "Up"
        case 20: return "Down"
        case 21: return "Left"
        case 22: return "Right"
        case 23: return "Select"
        case 66: return "Enter"
        case 67: return "Backspace"
        case 4: return "Back"
        case 3: return "Home"
        case 24: return "VolumeUp"
        case 25: return "VolumeDown"
        case 164: return "VolumeMute"
        case 85, 126, 127: return "Play"
        case 89, 88: return "Rev"
        case 90, 87: return "Fwd"
        case 165, 82, 176: return "Info"
        case 166: return "ChannelUp"
        case 167: return "ChannelDown"
        case 84: return "Search"
        default: return nil
        }
    }

    public static func rokuKeyPath(_ key: String) -> String { "/keypress/\(key)" }
    public static func rokuLit(_ ch: Character) -> String { "/keypress/Lit_" + enc(String(ch)) }

    public struct RokuInfo: Equatable { public let name, model, mac: String; public let isTV: Bool; public let power: String }

    public static func rokuInfo(_ x: String) -> RokuInfo? {
        guard x.contains("<device-info") else { return nil }
        var name = xml(x, "user-device-name")
        if name.isEmpty { name = xml(x, "friendly-device-name") }
        if name.isEmpty { name = xml(x, "default-device-name") }
        var model = xml(x, "friendly-model-name")
        if model.isEmpty { model = (xml(x, "vendor-name") + " " + xml(x, "model-name")).trimmingCharacters(in: .whitespaces) }
        var mac = xml(x, "ethernet-mac")
        if mac.isEmpty || xml(x, "supports-ethernet") != "true" {
            let wifi = xml(x, "wifi-mac")
            if !wifi.isEmpty { mac = wifi }
        }
        return RokuInfo(name: name.isEmpty ? "Roku" : name, model: model, mac: mac,
                        isTV: xml(x, "is-tv") == "true", power: xml(x, "power-mode"))
    }

    public static func rokuApps(_ x: String) -> [NetTVApp] {
        guard let re = try? NSRegularExpression(pattern: "<app\\s+([^>]*)>([^<]*)</app>") else { return [] }
        var out: [NetTVApp] = []
        for m in re.matches(in: x, range: NSRange(x.startIndex..., in: x)) {
            guard out.count < 300, let a = Range(m.range(at: 1), in: x), let n = Range(m.range(at: 2), in: x),
                  let id = first("\\bid=\"([A-Za-z0-9][\\w.\\-]{0,60})\"", in: String(x[a])) else { continue }
            let name = unescape(String(x[n]).trimmingCharacters(in: .whitespacesAndNewlines))
            if name.isEmpty || out.contains(where: { $0.id == id }) { continue }
            out.append(NetTVApp(name: name, id: id, icon: ""))
        }
        return out
    }

    private static func rokuAppID(_ word: String, _ usual: String, _ apps: [NetTVApp]) -> String? {
        if let a = apps.first(where: { $0.name.lowercased().replacingOccurrences(of: " ", with: "").contains(word) }) { return a.id }
        return apps.isEmpty ? usual : nil
    }

    public static func rokuLaunch(_ link: String, apps: [NetTVApp]) -> String? {
        let link = link.trimmingCharacters(in: .whitespaces)
        guard !link.isEmpty else { return nil }
        if apps.contains(where: { $0.id == link }) { return "/launch/\(link)" }
        let s = link.lowercased()
        if s.contains("youtube") || s.contains("youtu.be") {
            guard let id = rokuAppID("youtube", "837", apps) else { return nil }
            return "/launch/\(id)" + (youtubeID(link).map { "?contentId=\($0)&mediaType=live" } ?? "")
        }
        let known = [("netflix", "12"), ("primevideo", "13"), ("amazon", "13"), ("disney", "291097"),
                     ("spotify", "22297"), ("plex", "13535"), ("tubi", "41468")]
        for (word, usual) in known where s.contains(word) {
            let w = word == "primevideo" || word == "amazon" ? "prime" : word
            return rokuAppID(w, usual, apps).map { "/launch/\($0)" }
        }
        if apps.isEmpty, matches(link, "[A-Za-z0-9][\\w.\\-]{0,60}"), !s.contains("://") { return "/launch/\(link)" }
        return nil
    }

    public static func rokuPlay(url: String, title: String, mime: String) -> String {
        let m = mime.lowercased(), name = enc(title)
        if m.hasPrefix("image/") { return "/input/\(rokuPlayer)?t=p&u=\(enc(url))&tr=crossfade" }
        if m.hasPrefix("audio/") {
            let fmt = m.contains("mp4") || m.contains("aac") || m.contains("m4a") ? "m4a" : m.contains("flac") ? "flac" : "mp3"
            return "/input/\(rokuPlayer)?t=a&u=\(enc(url))&songname=\(name)&songformat=\(fmt)"
        }
        let fmt = m.contains("mpegurl") || url.lowercased().contains(".m3u8") ? "hls"
            : m.contains("matroska") ? "mkv" : m.contains("dash") ? "dash" : "mp4"
        return "/input/\(rokuPlayer)?t=v&u=\(enc(url))&videoName=\(name)&videoFormat=\(fmt)"
    }

    // MARK: - Philips (JointSpace, JSON over HTTP :1925)

    public static func philipsKey(_ code: Int32) -> String? {
        switch code {
        case 19: return "CursorUp"
        case 20: return "CursorDown"
        case 21: return "CursorLeft"
        case 22: return "CursorRight"
        case 23, 66: return "Confirm"
        case 4: return "Back"
        case 3: return "Home"
        case 24: return "VolumeUp"
        case 25: return "VolumeDown"
        case 164: return "Mute"
        case 26: return "Standby"
        case 85: return "PlayPause"
        case 126: return "Play"
        case 127: return "Pause"
        case 86: return "Stop"
        case 89: return "Rewind"
        case 90: return "FastForward"
        case 87: return "Next"
        case 88: return "Previous"
        case 165: return "Info"
        case 166: return "ChannelStepUp"
        case 167: return "ChannelStepDown"
        case 175: return "Subtitle"
        case 178: return "Source"
        case 82, 176: return "Options"
        case 84: return "Find"
        case 183: return "RedColour"
        case 184: return "GreenColour"
        case 185: return "YellowColour"
        case 186: return "BlueColour"
        default: return digit(code).map { "Digit\($0)" }
        }
    }

    public static func philipsKeyBody(_ key: String) -> String { "{\"key\":\"\(key)\"}" }

    /// (name, model, API version) from GET /system; nil when it isn't a JointSpace answer.
    public static func philipsSystem(_ text: String) -> (String, String, Int)? {
        guard let m = json(text) as? [String: Any] else { return nil }
        guard m["api_version"] != nil || m["menulanguage"] != nil || m["softwareversion"] != nil
                || (m["name"] != nil && m["model"] != nil) else { return nil }
        let major = num(obj(m["api_version"]), "Major", 1)
        let name = str(m, "name").trimmingCharacters(in: .whitespaces)
        return (name.isEmpty ? "Philips TV" : name, str(m, "model").trimmingCharacters(in: .whitespaces),
                (1...9).contains(major) ? major : 1)
    }

    /// (level 0–100, muted, the TV's own min, max) from GET audio/volume.
    public static func philipsVolume(_ text: String) -> (level: Int, muted: Bool, min: Int, max: Int)? {
        let m = obj(json(text))
        let cur = num(m, "current", -1), lo = num(m, "min", 0), hi = num(m, "max", 60)
        guard cur >= 0, hi > lo else { return nil }
        let clamped: Int = Swift.min(hi, Swift.max(lo, cur))
        let share: Double = Double(clamped - lo) / Double(hi - lo)
        let pct: Int = Int((share * 100).rounded())
        return (pct, bool(m, "muted"), lo, hi)
    }

    public static func philipsVolumeBody(_ pct: Int, min lo: Int, max hi: Int) -> String {
        let p: Int = Swift.max(0, Swift.min(100, pct))
        let span: Double = Double(hi - lo)
        let v: Int = lo + Int((Double(p) * span / 100).rounded())
        return "{\"muted\":false,\"current\":\(v)}"
    }

    public static func philipsMACs(_ text: String) -> [String] {
        guard let list = json(text) as? [Any] else { return [] }
        var wired: [String] = [], other: [String] = []
        for x in list {
            let d = obj(x)
            guard let mac = mac(str(d, "mac")) else { continue }
            if str(d, "type").lowercased().contains("eth") { wired.append(mac) } else { other.append(mac) }
        }
        return wired + other
    }

    // MARK: - Panasonic Viera (UPnP SOAP :55000)

    public static let vieraNRC = "urn:panasonic-com:service:p00NetworkControl:1"
    public static let upnpRC = "urn:schemas-upnp-org:service:RenderingControl:1"
    public static let upnpAVT = "urn:schemas-upnp-org:service:AVTransport:1"
    public static let vieraNRCPath = "/nrc/control_0", vieraDMRPath = "/dmr/control_0", vieraDesc = "/nrc/ddd.xml"

    /// Play / pause is one button on the panel and two keys on a Viera ("PLAY" never pauses):
    /// pause and play in turn. `pauseNext` says which is next; the hub flips it only when the
    /// press really went out.
    public static func vieraKey(_ code: Int32, pauseNext: Bool) -> String? {
        vieraKey(code == 85 ? (pauseNext ? 127 : 126) : code)
    }

    public static func vieraKey(_ code: Int32) -> String? {
        let k: String
        switch code {
        case 19: k = "UP"
        case 20: k = "DOWN"
        case 21: k = "LEFT"
        case 22: k = "RIGHT"
        case 23, 66: k = "ENTER"
        case 4: k = "RETURN"
        case 3: k = "HOME"
        case 24: k = "VOLUP"
        case 25: k = "VOLDOWN"
        case 164: k = "MUTE"
        case 26: k = "POWER"
        case 126, 85: k = "PLAY"
        case 127: k = "PAUSE"
        case 86: k = "STOP"
        case 89: k = "REW"
        case 90: k = "FF"
        case 87: k = "SKIP_NEXT"
        case 88: k = "SKIP_PREV"
        case 165: k = "INFO"
        case 166: k = "CH_UP"
        case 167: k = "CH_DOWN"
        case 172: k = "EPG"
        case 175: k = "STTL"
        case 178: k = "CHG_INPUT"
        case 82, 176: k = "MENU"
        case 111: k = "CANCEL"
        case 183: k = "RED"
        case 184: k = "GREEN"
        case 185: k = "YELLOW"
        case 186: k = "BLUE"
        default:
            guard let d = digit(code) else { return nil }
            k = "D\(d)"
        }
        return "NRC_\(k)-ONOFF"
    }

    /// (SOAPACTION header, body). `args`: name, value pairs in order.
    public static func soap(_ service: String, _ action: String, _ args: [(String, String)] = []) -> (String, String) {
        var b = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
        b += "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
        b += "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"
        b += "<u:\(action) xmlns:u=\"\(service)\">"
        for (k, v) in args { b += "<\(k)>\(esc(v))</\(k)>" }
        b += "</u:\(action)></s:Body></s:Envelope>"
        return ("\"\(service)#\(action)\"", b)
    }

    public static func vieraSendKey(_ key: String) -> (String, String) { soap(vieraNRC, "X_SendKey", [("X_KeyEvent", key)]) }
    public static func getVolume() -> (String, String) { soap(upnpRC, "GetVolume", [("InstanceID", "0"), ("Channel", "Master")]) }
    public static func setVolume(_ level: Int) -> (String, String) {
        soap(upnpRC, "SetVolume", [("InstanceID", "0"), ("Channel", "Master"), ("DesiredVolume", String(max(0, min(100, level))))])
    }
    public static func avPlay() -> (String, String) { soap(upnpAVT, "Play", [("InstanceID", "0"), ("Speed", "1")]) }

    public static func avSetURI(url: String, title: String, mime: String) -> (String, String) {
        let m = mime.isEmpty ? "video/mp4" : mime
        let cls = m.hasPrefix("audio/") ? "object.item.audioItem.musicTrack"
            : m.hasPrefix("image/") ? "object.item.imageItem.photo" : "object.item.videoItem"
        let name = esc(title.isEmpty ? "Flingport" : title)
        var didl = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
        didl += "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\">"
        didl += "<dc:title>\(name)</dc:title><upnp:class>\(cls)</upnp:class>"
        didl += "<res protocolInfo=\"http-get:*:\(esc(m)):*\">\(esc(url))</res></item></DIDL-Lite>"
        return soap(upnpAVT, "SetAVTransportURI", [("InstanceID", "0"), ("CurrentURI", url), ("CurrentURIMetaData", didl)])
    }

    public static func volumeOf(_ x: String) -> Int? {
        let v = xml(x, "CurrentVolume")
        return matches(v, "\\d{1,3}") ? min(100, Int(v) ?? 0) : nil
    }

    public static func vieraInfo(_ x: String) -> (String, String)? {
        guard x.contains("p00NetworkControl") || xml(x, "manufacturer").lowercased().contains("panasonic") else { return nil }
        let name = xml(x, "friendlyName")
        var model = xml(x, "modelNumber")
        if model.isEmpty { model = xml(x, "modelName") }
        return (name.isEmpty ? "Panasonic Viera" : name, model)
    }
}

/// An app on a network TV: its name, the TV's own id, an icon URL the TV serves (LG) or "".
public struct NetTVApp: Codable, Equatable, Hashable, Sendable {
    public let name: String
    public let id: String
    public let icon: String
    public init(name: String, id: String, icon: String) { self.name = name; self.id = id; self.icon = icon }
}

/// A network TV as Flingport remembers it.
public struct NetTV: Codable, Equatable, Hashable, Sendable {
    public var kind: NetTVKind
    public var ip: String
    public var name: String
    public var model: String
    public var mac: String = ""
    public var mac2: String = ""
    public var uuid: String = ""
    /// Philips: the JointSpace API version (1, 5, 6).
    public var api: Int = 1

    public init(kind: NetTVKind, ip: String, name: String, model: String) {
        self.kind = kind; self.ip = ip; self.name = name; self.model = model
    }

    public var device: DeviceInfo {
        DeviceInfo(ip: ip, name: name, model: model.isEmpty ? kind.maker : model)
    }

    /// What `info` says replaces what was known; what it doesn't say stays.
    func merged(with info: NetTV) -> NetTV {
        var n = info
        if n.name.isEmpty { n.name = name }
        if n.model.isEmpty { n.model = model }
        if n.mac.isEmpty { n.mac = mac }
        if n.mac2.isEmpty { n.mac2 = mac2 }
        if n.uuid.isEmpty { n.uuid = uuid }
        return n
    }
}
