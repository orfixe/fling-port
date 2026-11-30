// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** mDNS discovery of Chromecast / Google TV devices (_googlecast._tcp). Each start() is a new
 *  search: devices it doesn't find again within SWEEP_MS leave the list (TVs of another Wi‑Fi). */
@SuppressWarnings("deprecation")
final class Discovery {
    static final class Device {
        final String name, host, model;
        Device(String name, String host, String model) { this.name = name; this.host = host; this.model = model; }
    }

    interface Listener { void onDevices(List<Device> devices); }

    private static final String TYPE = "_googlecast._tcp.";
    private static final long SWEEP_MS = 12_000, BUSY_RETRY_MS = 300;

    private final NsdManager nsd;
    private final WifiManager wifi;
    private final Listener l;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WifiManager.MulticastLock lock;
    private NsdManager.DiscoveryListener discovery;

    private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
    private boolean resolving;
    private final Map<String, Device> byHost = new LinkedHashMap<>();
    private final Map<String, String> hostByService = new LinkedHashMap<>();
    private final Set<String> seen = new HashSet<>();               // services resolved in this search
    private int search;                                             // a resolve from an older search doesn't count
    private final Runnable sweep = this::sweep;

    Discovery(Context ctx, Listener l) {
        this.nsd = (NsdManager) ctx.getApplicationContext().getSystemService(Context.NSD_SERVICE);
        this.wifi = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        this.l = l;
    }

    synchronized void start() {
        if (discovery != null) return;
        try {
            lock = wifi.createMulticastLock("fling-mdns");
            lock.setReferenceCounted(false);
            lock.acquire();
        } catch (Exception ignored) {}
        seen.clear();
        search++;
        final NsdManager.DiscoveryListener mine = new NsdManager.DiscoveryListener() {
            public void onStartDiscoveryFailed(String t, int code) {
                Diag.log("mdns", "start failed: " + code);
                synchronized (Discovery.this) { if (discovery == this) discovery = null; }
            }
            public void onStopDiscoveryFailed(String t, int code) { Diag.log("mdns", "stop failed: " + code); }
            public void onDiscoveryStarted(String t) {}
            public void onDiscoveryStopped(String t) {}
            public void onServiceFound(NsdServiceInfo info) { enqueue(info); }
            public void onServiceLost(NsdServiceInfo info) { lost(info.getServiceName()); }
        };
        discovery = mine;
        try {
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, mine);
        } catch (Exception e) {
            Diag.log("mdns", "start: " + e);
            discovery = null;
            return;
        }
        main.removeCallbacks(sweep);
        main.postDelayed(sweep, SWEEP_MS);
    }

    synchronized void stop() {
        main.removeCallbacks(sweep);
        search++;
        if (discovery != null) {
            try { nsd.stopServiceDiscovery(discovery); } catch (Exception ignored) {}
            discovery = null;
        }
        queue.clear();
        resolving = false;
        if (lock != null) {
            try { lock.release(); } catch (Exception ignored) {}
            lock = null;
        }
    }

    /** End of a search: what wasn't found again is gone. */
    private void sweep() {
        List<Device> snapshot;
        synchronized (this) {
            if (discovery == null) return;
            boolean changed = false;
            for (Iterator<Map.Entry<String, String>> it = hostByService.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, String> e = it.next();
                if (seen.contains(e.getKey())) continue;
                it.remove();
                if (!hostByService.containsValue(e.getValue()) && byHost.remove(e.getValue()) != null) {
                    Diag.log("mdns", "gone: " + e.getValue());
                    changed = true;
                }
            }
            if (!changed) return;
            snapshot = sorted();
        }
        l.onDevices(snapshot);
    }

    private synchronized void enqueue(NsdServiceInfo info) {
        for (NsdServiceInfo q : queue) if (q.getServiceName().equals(info.getServiceName())) return;
        queue.add(info);
        next();
    }

    private synchronized void next() {
        if (resolving || queue.isEmpty() || discovery == null) return;
        resolving = true;
        NsdServiceInfo info = queue.poll();
        final int mine = search;
        try {
            nsd.resolveService(info, new NsdManager.ResolveListener() {
                public void onResolveFailed(NsdServiceInfo i, int code) {
                    synchronized (Discovery.this) {
                        resolving = false;
                        if (code == NsdManager.FAILURE_ALREADY_ACTIVE) {
                            queue.add(i);
                            main.postDelayed(Discovery.this::next, BUSY_RETRY_MS);   // not in a tight loop
                            return;
                        }
                    }
                    Diag.log("mdns", "resolve failed: " + i.getServiceName() + " (" + code + ")");
                    next();
                }
                public void onServiceResolved(NsdServiceInfo i) {
                    resolved(i, mine);
                    synchronized (Discovery.this) { resolving = false; }
                    next();
                }
            });
        } catch (Exception e) {
            Diag.log("mdns", "resolve " + info.getServiceName() + ": " + e);
            resolving = false;
            main.post(this::next);                                    // the rest of the queue still goes
        }
    }

    /** The IPv4 of a resolved service. Android 14+ lists every address; the first is often IPv6. */
    private static Inet4Address ipv4(NsdServiceInfo i) {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                for (InetAddress a : i.getHostAddresses()) if (a instanceof Inet4Address) return (Inet4Address) a;
            } catch (Exception ignored) {}
        }
        InetAddress a = i.getHost();
        return a instanceof Inet4Address ? (Inet4Address) a : null;
    }

    private void resolved(NsdServiceInfo i, int from) {
        Inet4Address addr = ipv4(i);
        if (addr == null) {                                   // IPv6 only: Cast/ADB prompts and broken routes
            Diag.log("mdns", "no IPv4: " + i.getServiceName());
            return;
        }
        String host = addr.getHostAddress();
        Map<String, byte[]> attrs = i.getAttributes();
        String name = attr(attrs, "fn");
        if (name == null || name.isEmpty()) name = i.getServiceName();
        String model = attr(attrs, "md");
        List<Device> snapshot;
        synchronized (this) {
            if (from != search) return;                       // started before stop(): another search's result
            seen.add(i.getServiceName());
            Device prev = byHost.get(host);
            String oldHost = hostByService.put(i.getServiceName(), host);
            if (oldHost != null && !oldHost.equals(host) && !hostByService.containsValue(oldHost))
                byHost.remove(oldHost);                       // the TV got a new address
            if (prev != null && prev.name.equals(name) && eq(prev.model, model) && oldHost != null) return;
            Diag.log("mdns", "found: " + name + (model == null ? "" : " (" + model + ")") + " " + host);
            byHost.put(host, new Device(name, host, model));
            snapshot = sorted();
        }
        l.onDevices(snapshot);
    }

    private void lost(String serviceName) {
        List<Device> snapshot;
        synchronized (this) {
            String host = hostByService.remove(serviceName);
            if (host == null || byHost.remove(host) == null) return;
            snapshot = sorted();
        }
        l.onDevices(snapshot);
    }

    private List<Device> sorted() {
        List<Device> list = new ArrayList<>(byHost.values());
        list.sort(Comparator.comparing(d -> d.name.toLowerCase()));
        return list;
    }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    private static String attr(Map<String, byte[]> attrs, String key) {
        if (attrs == null) return null;
        byte[] v = attrs.get(key);
        return v == null ? null : new String(v, StandardCharsets.UTF_8);
    }
}
