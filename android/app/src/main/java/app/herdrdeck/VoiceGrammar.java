package app.herdrdeck;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic voice command grammar. Anything that does not match a
 * command is dictation for the selected agent.
 */
final class VoiceGrammar {
    enum Kind { HOST, SWITCH, TELL, PRESS, NEW_SESSION, STATUS, READ_BACK, NEXT_TAB, PREVIOUS_TAB, HUD_BIGGER, HUD_SMALLER, DICTATE }

    static final class Command {
        final Kind kind;
        final String target;
        final String text;

        Command(Kind kind, String target, String text) {
            this.kind = kind;
            this.target = target;
            this.text = text;
        }
    }

    static final Map<String, String> SPOKEN_KEYS = new HashMap<>();

    static {
        SPOKEN_KEYS.put("enter", "enter");
        SPOKEN_KEYS.put("return", "enter");
        SPOKEN_KEYS.put("escape", "esc");
        SPOKEN_KEYS.put("cancel", "esc");
        SPOKEN_KEYS.put("interrupt", "ctrl-c");
        SPOKEN_KEYS.put("control c", "ctrl-c");
        SPOKEN_KEYS.put("up", "up");
        SPOKEN_KEYS.put("down", "down");
        SPOKEN_KEYS.put("tab", "tab");
        SPOKEN_KEYS.put("shift tab", "shift-tab");
        SPOKEN_KEYS.put("yes", "y");
        SPOKEN_KEYS.put("no", "n");
        SPOKEN_KEYS.put("one", "1");
        SPOKEN_KEYS.put("two", "2");
        SPOKEN_KEYS.put("three", "3");
        SPOKEN_KEYS.put("1", "1");
        SPOKEN_KEYS.put("2", "2");
        SPOKEN_KEYS.put("3", "3");
        SPOKEN_KEYS.put("option one", "1");
        SPOKEN_KEYS.put("option two", "2");
        SPOKEN_KEYS.put("option three", "3");
    }

    private static final Pattern HOST = Pattern.compile(
            "^(?:switch (?:to )?host(?: to)?|use host|connect to|change host to|host) (.+)$");
    private static final Pattern SWITCH = Pattern.compile("^(?:switch to|open|go to|show) (.+)$");
    private static final Pattern TELL = Pattern.compile("^(?:tell|ask|send to) ([\\w -]+?)(?: to|,|:)\\s+(.+)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PRESS = Pattern.compile("^press (.+)$");
    private static final Pattern NEW = Pattern.compile("^new (claude|codex)(?: tab| session)?(?: (?:called|named))? ?(.*)$");

    private VoiceGrammar() {}

    static Command parse(String raw) {
        String text = raw == null ? "" : raw.trim();
        String lower = text.toLowerCase(Locale.US).replaceAll("[.!?]+$", "").trim();
        Matcher m;
        if ((m = HOST.matcher(lower)).matches()) return new Command(Kind.HOST, m.group(1).trim(), null);
        if ((m = SWITCH.matcher(lower)).matches()) return new Command(Kind.SWITCH, m.group(1).trim(), null);
        if ((m = TELL.matcher(text.replaceAll("[.!?]+$", ""))).matches()) {
            return new Command(Kind.TELL, m.group(1).trim(), m.group(2).trim());
        }
        if ((m = PRESS.matcher(lower)).matches()) {
            String key = SPOKEN_KEYS.get(m.group(1).trim());
            return key == null ? new Command(Kind.DICTATE, null, text) : new Command(Kind.PRESS, null, key);
        }
        if ((m = NEW.matcher(lower)).matches()) return new Command(Kind.NEW_SESSION, m.group(1), m.group(2).trim());
        if (lower.matches("^(status|what'?s running|summary)$")) return new Command(Kind.STATUS, null, null);
        if (lower.matches("^(read (it|that|back)|read last)$")) return new Command(Kind.READ_BACK, null, null);
        if (lower.matches("^(next|next tab)$")) return new Command(Kind.NEXT_TAB, null, null);
        if (lower.matches("^(previous|previous tab|back)$")) return new Command(Kind.PREVIOUS_TAB, null, null);
        if (lower.matches("^(bigger|larger|zoom in)( text)?$")) return new Command(Kind.HUD_BIGGER, null, null);
        if (lower.matches("^(smaller|zoom out)( text)?$")) return new Command(Kind.HUD_SMALLER, null, null);
        return new Command(Kind.DICTATE, null, text);
    }
}
