package app.herdrdeck;

import java.util.ArrayList;
import java.util.List;

/** Pure text layout for the HUD: hard-wrap to a column count and take a window from the tail. */
final class HudText {
    private HudText() {}

    static List<String> wrap(String text, int columns) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty() || columns <= 0) return out;
        String[] lines = text.replace("\r", "").split("\n", -1);
        for (String line : lines) {
            String clean = stripTrailing(line);
            if (clean.isEmpty()) {
                out.add("");
                continue;
            }
            for (int start = 0; start < clean.length(); start += columns) {
                out.add(clean.substring(start, Math.min(clean.length(), start + columns)));
            }
        }
        // Drop trailing blank lines so the prompt sits at the bottom.
        while (!out.isEmpty() && out.get(out.size() - 1).trim().isEmpty()) out.remove(out.size() - 1);
        return out;
    }

    /** Window of {@code rows} lines ending {@code scrollBack} lines above the bottom. */
    static List<String> window(List<String> wrapped, int rows, int scrollBack) {
        if (rows <= 0 || wrapped.isEmpty()) return new ArrayList<>();
        int back = Math.max(0, Math.min(scrollBack, Math.max(0, wrapped.size() - rows)));
        int end = wrapped.size() - back;
        int start = Math.max(0, end - rows);
        return new ArrayList<>(wrapped.subList(start, end));
    }

    static int maxScrollBack(int wrappedCount, int rows) {
        return Math.max(0, wrappedCount - rows);
    }

    private static String stripTrailing(String s) {
        int end = s.length();
        while (end > 0 && Character.isWhitespace(s.charAt(end - 1))) end--;
        return s.substring(0, end);
    }
}
