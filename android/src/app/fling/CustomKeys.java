// SPDX-License-Identifier: MIT
// Copyright (c) 2026 orfixe and the Fling port contributors
package app.fling;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The person's own remote keys ("Свои кнопки"): any TV key, an app, a piece of text or a volume
 *  level, in the order they put them, with the names they gave. Plain Java (no Android), kept in
 *  prefs "fling" / "custom_keys" as one line:
 *    v1;k:85:Пауза:pause;a:com.netflix.ninja:Netflix:;t:hello%3Bworld:Привет:;v:20:Тихо:
 *  Fields are %-escaped (%, ;, :), unknown kinds and broken entries are dropped on load, so an
 *  older or newer Flingport reads it safely. At most MAX keys.
 *
 *  kinds:  k  an Android key code (Atv.* — sent like the remote's own keys)
 *          a  an app package (opened like an app tile)
 *          t  text typed into the TV's focused field
 *          v  a volume level 0–100 (the TV behind a box goes there at once; else the TV's volume) */
final class CustomKeys {
    static final int MAX = 24;

    static final class Key {
        final String kind, value;
        String label, icon;          // icon: a Ui.Glyph name, or "" for a text key

        Key(String kind, String value, String label, String icon) {
            this.kind = kind;
            this.value = value;
            this.label = label == null ? "" : label;
            this.icon = icon == null ? "" : icon;
        }
    }

    /** One choice in the "+" catalogue: what it is called, its key code, its glyph ("" = a word). */
    static final class Choice {
        final String label, icon;
        final int code;

        Choice(String label, int code, String icon) {
            this.label = label;
            this.code = code;
            this.icon = icon;
        }
    }

    /** The catalogue for "+", by group (the groups' names are the first item of each array). */
    static final List<Choice[]> GROUPS = Arrays.asList(
            new Choice[]{new Choice("Навигация", 0, ""),
                    new Choice("Вверх", 19, "up"), new Choice("Вниз", 20, "down"), new Choice("Влево", 21, "left"),
                    new Choice("Вправо", 22, "right"), new Choice("OK", 23, ""), new Choice("Назад", 4, "back"),
                    new Choice("Домой", 3, "home"), new Choice("Меню", 82, "more"), new Choice("Поиск", 84, "")},
            new Choice[]{new Choice("Воспроизведение", 0, ""),
                    new Choice("Играть / пауза", 85, "play"), new Choice("Стоп", 86, "stop"),
                    new Choice("Назад 10 с", 89, "back30"), new Choice("Вперёд 10 с", 90, "fwd30"),
                    new Choice("Предыдущее", 88, "prev"), new Choice("Следующее", 87, "next"),
                    new Choice("Субтитры", 175, ""), new Choice("Аудиодорожка", 222, "")},
            new Choice[]{new Choice("Громкость", 0, ""),
                    new Choice("Громче", 24, "spk_plus"), new Choice("Тише", 25, "spk_minus"),
                    new Choice("Без звука", 164, "spk_slash")},
            new Choice[]{new Choice("Каналы и цифры", 0, ""),
                    new Choice("Канал +", 166, ""), new Choice("Канал −", 167, ""), new Choice("Источник", 178, ""),
                    new Choice("Телегид", 172, ""), new Choice("Инфо", 165, ""),
                    new Choice("0", 7, ""), new Choice("1", 8, ""), new Choice("2", 9, ""), new Choice("3", 10, ""),
                    new Choice("4", 11, ""), new Choice("5", 12, ""), new Choice("6", 13, ""), new Choice("7", 14, ""),
                    new Choice("8", 15, ""), new Choice("9", 16, "")},
            new Choice[]{new Choice("Цветные кнопки", 0, ""),
                    new Choice("Красная", 183, ""), new Choice("Зелёная", 184, ""),
                    new Choice("Жёлтая", 185, ""), new Choice("Синяя", 186, "")},
            new Choice[]{new Choice("Питание", 0, ""),
                    new Choice("Вкл / выкл", 26, "power"), new Choice("Включить", 224, "power"),
                    new Choice("Сон", 223, "moon")});

    final List<Key> keys = new ArrayList<>();

    boolean add(Key k) {
        if (keys.size() >= MAX || k == null || !valid(k.kind, k.value)) return false;
        keys.add(k);
        return true;
    }

    /** Moves key i one place left (-1) or right (+1); false at the ends. */
    boolean move(int i, int dir) {
        int j = i + dir;
        if (i < 0 || i >= keys.size() || j < 0 || j >= keys.size()) return false;
        Key k = keys.get(i);
        keys.set(i, keys.get(j));
        keys.set(j, k);
        return true;
    }

    static boolean valid(String kind, String value) {
        if (value == null || value.isEmpty() || value.length() > 500) return false;
        switch (kind) {
            case "k": {
                int c = num(value, -1);
                return c > 0 && c < 400;
            }
            case "a": return value.matches("[A-Za-z][\\w]*(\\.[\\w]+)+") || SamsungProto.parseLink(value) != null;   // a package, or a Samsung's own app
            case "t": return true;
            case "v": {
                int v = num(value, -1);
                return v >= 0 && v <= 100;
            }
            default: return false;
        }
    }

    @Override public String toString() {
        StringBuilder b = new StringBuilder("v1");
        for (Key k : keys) {
            b.append(';').append(k.kind).append(':').append(esc(k.value)).append(':')
                    .append(esc(k.label)).append(':').append(esc(k.icon));
        }
        return b.toString();
    }

    /** Never fails: anything it doesn't know is left out. */
    static CustomKeys parse(String s) {
        CustomKeys c = new CustomKeys();
        if (s == null || !s.startsWith("v")) return c;
        String[] parts = s.split(";", -1);
        for (int i = 1; i < parts.length && c.keys.size() < MAX; i++) {
            String[] f = parts[i].split(":", -1);
            if (f.length < 3) continue;
            String kind = f[0], value = unesc(f[1]), label = unesc(f[2]), icon = f.length > 3 ? unesc(f[3]) : "";
            if (!icon.matches("[a-z_0-9]*")) icon = "";
            c.add(new Key(kind, value, label, icon));
        }
        return c;
    }

    static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : (s == null ? "" : s).toCharArray()) {
            if (ch == '%' || ch == ';' || ch == ':') b.append('%').append(String.format("%02X", (int) ch));
            else b.append(ch);
        }
        return b.toString();
    }

    static String unesc(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '%' && i + 2 < s.length()) {
                try {
                    b.append((char) Integer.parseInt(s.substring(i + 1, i + 3), 16));
                    i += 2;
                    continue;
                } catch (NumberFormatException ignored) {}
            }
            b.append(ch);
        }
        return b.toString();
    }

    private static int num(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }
}
