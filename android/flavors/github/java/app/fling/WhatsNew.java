// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
// Port of Fling by Damion Rashford and Tatiana, with their permission - see CREDITS.md and NOTICE
package app.fling;

/** A GitHub release body (Markdown) → the "what's new" list for the update window and the
 *  notification. The Russian part sits between <!-- ru --> and <!-- /ru --> (inside a collapsed
 *  <details> on GitHub); the rest is English. Dropped: callouts (> …), code blocks, the
 *  "Verify your download" section, HTML and the changelog link. */
final class WhatsNew {
    private WhatsNew() {}

    static final int MAX = 1500;

    static String of(String body, boolean russian) {
        if (body == null) return "";
        body = body.replace("\r", "");
        int a = body.indexOf("<!-- ru -->"), b = body.indexOf("<!-- /ru -->");
        String part;
        if (a >= 0 && b > a) part = russian ? body.substring(a + 11, b) : body.substring(0, a) + body.substring(b + 12);
        else part = body;
        StringBuilder out = new StringBuilder();
        boolean code = false, skip = false;
        for (String line : part.split("\n")) {
            String t = line.trim();
            if (t.startsWith("```")) { code = !code; continue; }
            if (code || t.isEmpty() || t.startsWith(">") || t.startsWith("<")) continue;
            if (t.startsWith("#")) {
                String h = clean(t.replaceFirst("^#+\\s*", ""));
                skip = h.toLowerCase(java.util.Locale.ROOT).contains("verify") || h.toLowerCase(java.util.Locale.ROOT).contains("провер");
                if (!skip && !h.isEmpty()) out.append(out.length() > 0 ? "\n" : "").append(h).append("\n");
                continue;
            }
            if (skip || t.startsWith("**Full changelog") || t.startsWith("**Полный")) continue;
            String indent = line.startsWith("  ") ? "   " : "";
            if (t.startsWith("- ") || t.startsWith("* ")) out.append(indent).append("• ").append(clean(t.substring(2))).append("\n");
            else out.append(clean(t)).append("\n");
        }
        String s = out.toString().trim();
        return s.length() > MAX ? s.substring(0, s.lastIndexOf('\n', MAX) > 0 ? s.lastIndexOf('\n', MAX) : MAX) + "\n…" : s;
    }

    /** Markdown marks off: **bold**, *em*, `code`, [text](link), a leading emoji. */
    static String clean(String s) {
        s = s.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        s = s.replace("**", "").replace("`", "");
        s = s.replaceAll("(?<![\\w*])\\*([^*]+)\\*(?![\\w*])", "$1");
        s = s.replaceFirst("^[^\\p{L}\\p{N}«\"(]+\\s*", "");
        return s.trim();
    }
}
