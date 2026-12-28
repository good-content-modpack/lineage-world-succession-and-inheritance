package com.goodcontent.lineage.worldshaping.world;

import java.util.List;

/** Pure bounded payload rules shared by placement and tests. */
public final class ArchiveText {
    private ArchiveText() {}
    public static List<String> pages(String text) {
        if (text == null) throw new IllegalArgumentException("Missing archive book");
        List<String> pages = List.of(text.split("\n", -1));
        if (pages.size() > 4 || pages.stream().anyMatch(page -> page.length() > 256))
            throw new IllegalArgumentException("Archive book exceeds four pages of 256 characters");
        return pages;
    }
    /** Preserve intentional trailing blank pages unless the player clears the actual book content. */
    public static String editedBook(String original, String[] draft) {
        if (draft.length != 4) throw new IllegalArgumentException("Archive book editor requires four slots");
        List<String> prior = pages(original);
        boolean changed = false;
        int lastText = -1;
        for (int i = 0; i < draft.length; i++) {
            if (!draft[i].equals(i < prior.size() ? prior.get(i) : "")) changed = true;
            if (!draft[i].isEmpty()) lastText = i;
        }
        if (!changed) return original;
        if (lastText < 0) return "";
        return String.join("\n", java.util.Arrays.copyOf(draft, Math.max(lastText + 1, prior.size())));
    }

    public static String plaque(String text) {
        if (text == null || text.length() > 256) throw new IllegalArgumentException("Archive plaque exceeds 256 characters");
        return text;
    }
    public record PlaqueDisplay(List<String> rows, List<String> overflowPages) {}

    /** Conservative vanilla-font layout, calculated without loading client font classes. */
    public static PlaqueDisplay plaqueDisplay(String value) {
        String text = plaque(value);
        List<String> all = wrap(text, 90);
        var rows = new java.util.ArrayList<>(all.subList(0, Math.min(all.size(), 4)));
        var overflow = new java.util.ArrayList<String>();
        if (all.size() > 4) {
            rows.set(3, "Archive book");
            List<String> bookLines = wrap(text, 104);
            for (int i = 0; i < bookLines.size(); i += 12) {
                overflow.add(String.join("\n", bookLines.subList(i, Math.min(i + 12, bookLines.size()))));
            }
        }
        while (rows.size() < 4) rows.add("");
        return new PlaqueDisplay(List.copyOf(rows), List.copyOf(overflow));
    }

    static int displayWidth(String text) { return text.codePoints().map(ArchiveText::advance).sum(); }
    private static int advance(int codePoint) { return codePoint == ' ' ? 4 : codePoint >= 32 && codePoint <= 126 ? 7 : 18; }

    private static List<String> wrap(String text, int limit) {
        var rows = new java.util.ArrayList<String>();
        for (String line : text.split("\n", -1)) {
            int start = 0;
            while (start < line.length()) {
                int cursor = start, width = 0, space = -1;
                while (cursor < line.length()) {
                    int glyph = line.codePointAt(cursor);
                    int advance = advance(glyph);
                    if (width + advance > limit) break;
                    if (glyph == ' ' && cursor > start) space = cursor;
                    width += advance;
                    cursor += Character.charCount(glyph);
                }
                if (cursor < line.length() && space > start) cursor = space;
                rows.add(line.substring(start, cursor));
                start = cursor;
                while (start < line.length() && line.charAt(start) == ' ') start++;
            }
            if (line.isEmpty()) rows.add("");
        }
        return rows;
    }

    /** Probe nearby offsets around each original ring point; still at most 64 blocks from spawn per axis. */
    public static int[] candidate(int index) {
        if (index < 0 || index >= 800) throw new IllegalArgumentException("Archive candidate outside bounded search");
        int ringPoint = index / 25;
        int local = index % 25;
        double angle = (ringPoint % 8) * Math.PI / 4;
        int radius = 14 * (1 + ringPoint / 8);
        return new int[]{(int)Math.round(radius * Math.cos(angle)) + (local % 5 - 2) * 4,
                (int)Math.round(radius * Math.sin(angle)) + (local / 5 - 2) * 4};
    }
}
