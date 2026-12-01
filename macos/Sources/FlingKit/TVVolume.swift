/// Port: the TV's own volume, as RemoteSetVolumeLevel reports it.
public struct TVVolume: Equatable, Sendable {
    public let level: Int
    public let max: Int
    public let muted: Bool
}

/// Port: HDMI-CEC "fixed volume" — the box's own level stays at its top while its volume keys
/// move the TV, so a slider of that level jumps back after every drag. Such a box gets the
/// volume keys instead of the slider until its level moves.
struct FixedVolume {
    private var hosts: Set<String> = []

    /// A walk gave up: the keys went out and the level stayed at the top.
    mutating func walkStuck(host: String, level: Int, max: Int, target: Int) {
        if level == max, target < level { hosts.insert(host) }
    }

    /// The level the panel shows for what the TV reported; nil on fixed volume.
    mutating func shown(_ volume: TVVolume?, host: String) -> TVVolume? {
        guard let volume else { return nil }
        if volume.level < volume.max { hosts.remove(host) }
        return hosts.contains(host) ? nil : volume
    }
}
