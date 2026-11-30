// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
import Foundation
import Darwin

/// Port: the network side shared by the LG / Roku / Philips / Viera remotes: plain HTTP
/// requests to the TV, SSDP, Wake-on-LAN.
public enum NetTVNet {

    /// The TV answered with an HTTP error: it is there and refused.
    public struct Refused: Error, Equatable { public let status: Int }

    /// One request; the answer's bytes. Throws Refused for a non-2xx answer.
    public static func http(_ method: String, _ url: String, body: String? = nil, type: String? = nil,
                            headers: [String: String] = [:], timeout: TimeInterval = 4) async throws -> Data {
        guard let u = URL(string: url) else { throw URLError(.badURL) }
        var req = URLRequest(url: u, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: timeout)
        req.httpMethod = method
        for (k, v) in headers { req.setValue(v, forHTTPHeaderField: k) }
        if method != "GET" {
            req.httpBody = Data((body ?? "").utf8)
            if let type { req.setValue(type, forHTTPHeaderField: "Content-Type") }
        }
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = timeout
        cfg.timeoutIntervalForResource = timeout + 2
        let session = URLSession(configuration: cfg, delegate: NoRedirect(), delegateQueue: nil)
        defer { session.finishTasksAndInvalidate() }
        let (data, resp) = try await session.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else { throw Refused(status: status) }
        return data
    }

    public static func text(_ method: String, _ url: String, body: String? = nil, type: String? = nil,
                            headers: [String: String] = [:], timeout: TimeInterval = 4) async throws -> String {
        String(decoding: try await http(method, url, body: body, type: type, headers: headers, timeout: timeout), as: UTF8.self)
    }

    private final class NoRedirect: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }

    /// Something answers on one of these TCP ports.
    public static func answers(_ host: String, ports: [Int], timeout: TimeInterval = 1.0) async -> Bool {
        await TVReachability.isReachable(host: host, ports: ports.compactMap { UInt16(exactly: $0) }, timeout: timeout)
    }

    /// Blocking: M-SEARCHes for `targets` (to the group, or to `only`), the raw answers by sender IP.
    public static func ssdp(targets: [String], timeout: TimeInterval, only: String? = nil) -> [(ip: String, text: String)] {
        let fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard fd >= 0 else { return [] }
        defer { close(fd) }
        var ttl: UInt8 = 2
        setsockopt(fd, IPPROTO_IP, IP_MULTICAST_TTL, &ttl, socklen_t(MemoryLayout<UInt8>.size))
        var tv = timeval(tv_sec: 0, tv_usec: 300_000)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))
        var dest = sockaddr_in()
        dest.sin_family = sa_family_t(AF_INET)
        dest.sin_port = UInt16(1900).bigEndian
        inet_pton(AF_INET, only ?? "239.255.255.250", &dest.sin_addr)
        for st in targets {
            let msg = Array(SamsungProtocol.mSearch(st).utf8)
            for _ in 0..<2 {
                withUnsafePointer(to: &dest) { p in
                    p.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                        _ = sendto(fd, msg, msg.count, 0, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
                    }
                }
            }
        }
        var out: [(ip: String, text: String)] = []
        var buf = [UInt8](repeating: 0, count: 65_535)
        let end = Date().addingTimeInterval(timeout)
        while Date() < end, out.count < 128 {
            var from = sockaddr_in()
            var len = socklen_t(MemoryLayout<sockaddr_in>.size)
            let n = withUnsafeMutablePointer(to: &from) { p in
                p.withMemoryRebound(to: sockaddr.self, capacity: 1) { recvfrom(fd, &buf, buf.count, 0, $0, &len) }
            }
            if n <= 0 {
                if errno == EAGAIN || errno == EWOULDBLOCK || errno == EINTR { continue }
                break
            }
            var addr = [CChar](repeating: 0, count: Int(INET_ADDRSTRLEN))
            inet_ntop(AF_INET, &from.sin_addr, &addr, socklen_t(INET_ADDRSTRLEN))
            out.append((only ?? String(cString: addr), String(decoding: buf[0..<n], as: UTF8.self)))
        }
        return out
    }

    /// Wake-on-LAN to every known card of the TV; false when none is known.
    @discardableResult
    public static func wake(_ tv: NetTV) -> Bool {
        let a = SamsungDiscovery.wake(mac: tv.mac, ip: tv.ip)
        let b = SamsungDiscovery.wake(mac: tv.mac2, ip: tv.ip)
        return a || b
    }
}
