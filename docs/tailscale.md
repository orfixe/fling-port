# Remote access over Tailscale

[По-русски](tailscale.ru.md)

With [Tailscale](https://tailscale.com), Flingport controls your TV from anywhere: from work, a
trip or your phone on mobile data. Flingport contains no VPN code. It relies on the official
Tailscale apps and only **reads** the computer's Tailscale status (`tailscale status --json`,
`tailscale ping`). It never runs `tailscale up`, `down`, `set` or `logout`, never changes your
tailnet's settings and opens nothing to the internet. The gateway mode (below), when you turn it
on, forwards the TV's ports only inside your tailnet.

## Two ways to reach the TV

Pick one in **Settings → Remote access**. Under the modes a checklist ticks each step by itself
(Tailscale installed, signed in, TVs chosen, the firewall, the TV answering) and says what's missing.

| | **Through this computer** (recommended) | **Directly to the TV** |
|---|---|---|
| Tailscale on | this computer and the phone / laptop | the TV and the phone / laptop |
| The computer at home | has to be on | not needed |
| Which TVs | any TV Flingport controls at home: Android / Google TV, Samsung, LG, Roku, Philips, Panasonic | Android / Google TV that can install Tailscale |

### Through this computer (the gateway)

Flingport on the home computer forwards the TV's ports from the computer's Tailscale address to the TV:

```
phone (tailnet) ──► 100.x.y.z:5555 (home computer) ──► 192.0.2.20:5555 (the TV)
```

1. Install Tailscale on the computer and sign in.
2. *Settings → Remote access → Through this computer*, and tick the TVs to serve.
3. Windows: **Allow in the firewall** (one rule, Windows asks for administrator approval). The rule
   lets in only the TV ports and only Tailscale addresses (`100.64.0.0/10`).
4. On the phone or laptop: install Tailscale with the same account, then add the TV in Flingport by
   the **computer's** Tailscale address (the checklist shows it; select it to copy).

What it forwards: ADB 5555 (to the TV's own ADB port), the remote 6466 / 6467, Cast 8008 / 8009;
Samsung 8001 / 8002 / 9197; LG 3000 / 3001; Roku 8060; Philips 1925; Panasonic 55000. Each TV keeps
its standard ports, so Flingport elsewhere finds them by itself. Two TVs of the same kind need the same
ports and can't share one computer address: the second one's clashing ports are shown, not taken.

Safety: the gateway listens **only on the computer's Tailscale address** (never on the home network
or the internet), accepts only tailnet addresses, and no other program can take over its ports.
It adds well under a millisecond per key press. With the computer asleep or off, the TV can't be
reached this way.

### Expert settings

*Expert* under the checklist (folded by default):

- **Gateway address**: Tailscale (automatic), or the address of another VPN on this computer —
  ZeroTier, NetBird, Headscale, WireGuard, OpenVPN. The gateway then listens on that address and
  lets in only that VPN's network; the firewall rule follows it (press *Allow in the firewall* again).
- **Own forwards**: `port → TV address:port`, e.g. `15555 → 192.0.2.21:5555` for a second Android TV
  (`adb connect <computer>:15555`). Type it and press Enter; ✕ removes it.
- **Connection log**: the last connections — who, which port, how much data, how long, or why the
  TV didn't answer. **Copy the state (JSON)** puts the whole gateway state on the clipboard for a
  problem report.

From the command line (for scripts and the Task Scheduler): `fling gateway on`, `fling gateway off`,
`fling gateway status` (prints the same JSON).

## 1. Install Tailscale (official sources only)

| Device | Where to get it |
|---|---|
| Windows, macOS, Linux | [tailscale.com/download](https://tailscale.com/download) |
| Android phone | Google Play: **Tailscale** (package `com.tailscale.ipn`) |
| Android TV / Google TV | Google Play on the TV: **Tailscale**, or Flingport's **Catalog** (*Tools… → Catalog*, or *Settings → Remote access → Install Tailscale on the TV…*): the official APK, checked and installed over ADB while you're at home |

Sign in to **the same account** on every device. On the TV, open Tailscale, sign in (it shows
a code or a QR code to confirm on your phone) and turn it on. In the TV's Tailscale settings,
turn on *Always-on* / start at boot, so the TV stays reachable after a restart.

## 2. Add the TV in Flingport

**Desktop.** Open the TV chooser (*Select* in the panel footer). The **Via Tailscale** group
lists the TVs on your tailnet with their online state; click **Add**. You can also type a
Tailscale address in the *Add by IP* field: `100.x.y.z` or a MagicDNS name (`living-room` or
`living-room.your-tailnet.ts.net`). Flingport checks which of Cast (8009), the remote (6466) and
ADB (5555) answer; any one is enough. *Settings → Remote access* shows the same list, what
works remotely and an example ACL.

**Phone.** Install the official Tailscale app, turn it on, and add the TV in Fling by its
Tailscale address (shown in the Tailscale app), just as you would add a TV by IP.

**Mac.** In the panel footer open the TV menu (*Switch* / *TVs*) → **TVs on Tailscale…** (also in
the menu-bar icon's right-click menu: *Remote access (Tailscale)…*). The window lists the TVs on
your tailnet with **Add**, takes a `100.x.y.z` address or a MagicDNS name, says what works away
from home and shows the example ACL. Flingport finds the Tailscale app's command line client by
itself (Tailscale.app or Homebrew) and only reads `tailscale status --json`. On the Mac the
remote works over the tailnet; casting tabs through catt needs the home network (see below).
A TV paired at home is tried with the same key on its Tailscale address; if it asks, pair once
more (*Pair* in the panel).

Pair the remote and allow ADB **once at home** (Connect TV); the pairing keeps working over
the tailnet.

## 3. What works remotely

| Feature | Over Tailscale |
|---|---|
| Remote: d-pad, volume, apps, typing, voice | Works |
| ADB: installing APKs, files, screenshots, console | Works |
| TV's live screen (LIVE, scrcpy) | Works on the computer; starts at the *Saver* quality (960 px, 2 Mbit/s), the quality menu changes it. LIVE on the phone is new in 0.4.1 and adapts its quality to the network — please test it and report |
| YouTube TV link (Lounge) | Works: it goes through YouTube's servers anyway |
| Casting links (Cast, port 8009) | Only if the TV's Cast service answers on its Tailscale address. Flingport checks when adding; if it doesn't, casting is switched off for that TV with a clear message |
| Casting files from the computer / phone | Only if the TV can reach the computer back (Tailscale address, firewall); not guaranteed |
| Finding TVs automatically (mDNS) | Doesn't cross Tailscale: add the TV by address |
| Bluetooth remote (Linux) | Local only |

While a Tailscale TV is selected, the panel footer shows **via Tailscale · 38 ms** (the
tooltip tells a direct connection from a relayed one). Flingport pings the TV now and then and,
when the connection comes back after a gap, reconnects the remote and ADB by itself
(backing off while the TV is away). Nothing listens on your computer: this only keeps Flingport's
own outgoing connections alive.

## 4. Security: limit who reaches the TV

ADB is full control of the TV. With Tailscale's default *allow all* policy, **every** device
on your tailnet can reach the TV's ADB port. Restrict it with an ACL:

1. In the [admin console](https://login.tailscale.com/admin/machines), open the TV →
   *Edit ACL tags* → add `tag:tv`.
2. In *Access controls*, add the rule below (use your login) and remove a catch-all
   `{"src": ["*"], "dst": ["*:*"]}` rule if you have one.

```jsonc
{
  "tagOwners": {"tag:tv": ["you@example.com"]},
  "acls": [
    // only your own devices reach the TV, and only the ports Flingport uses
    {"action": "accept", "src": ["you@example.com"],
     "dst": ["tag:tv:5555,6466,6467,8008,8009"]}
  ]
}
```

5555 is ADB, 6466/6467 the Android TV Remote, 8008/8009 Cast (drop them if you don't cast
remotely). Also: don't share the TV's machine with other people, and never use Tailscale
Funnel or router port forwarding for these ports.
