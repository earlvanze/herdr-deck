package app.herdrdeck;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class DeckTab {
    final String tabId;
    final String label;
    final String status;
    final String paneId;
    final String agent;
    final String name;
    final String title;
    final String cwd;

    DeckTab(String tabId, String label, String status, String paneId,
            String agent, String name, String title, String cwd) {
        this.tabId = tabId;
        this.label = label == null ? "" : label;
        this.status = status == null ? "unknown" : status;
        this.paneId = paneId;
        this.agent = agent;
        this.name = name;
        this.title = title == null ? "" : title;
        this.cwd = cwd;
    }

    boolean hasAgent() {
        return agent != null && !agent.isEmpty();
    }

    static List<DeckTab> parseState(JSONObject state) throws JSONException {
        List<DeckTab> tabs = new ArrayList<>();
        JSONArray array = state.getJSONArray("tabs");
        for (int i = 0; i < array.length(); i++) {
            JSONObject t = array.getJSONObject(i);
            tabs.add(new DeckTab(
                    t.getString("tab_id"),
                    t.optString("label", ""),
                    t.optString("status", "unknown"),
                    nullable(t, "pane_id"),
                    nullable(t, "agent"),
                    nullable(t, "name"),
                    t.optString("title", ""),
                    nullable(t, "cwd")));
        }
        return tabs;
    }

    private static String nullable(JSONObject json, String key) {
        return json.isNull(key) ? null : json.optString(key, null);
    }

    /** Spoken or typed name → tab: exact label, agent name, label prefix, contained label, title. */
    static DeckTab find(List<DeckTab> tabs, String spoken) {
        String n = spoken == null ? "" : spoken.toLowerCase(Locale.US).replaceAll("[^a-z0-9 ]", "").trim();
        if (n.isEmpty()) return null;
        for (DeckTab t : tabs) if (t.label.equalsIgnoreCase(n)) return t;
        String dashed = n.replace(' ', '-');
        for (DeckTab t : tabs) if (t.name != null && t.name.equalsIgnoreCase(dashed)) return t;
        for (DeckTab t : tabs) if (!t.label.isEmpty() && t.label.toLowerCase(Locale.US).startsWith(n)) return t;
        for (DeckTab t : tabs) if (!t.label.isEmpty() && n.contains(t.label.toLowerCase(Locale.US))) return t;
        for (DeckTab t : tabs) if (t.title.toLowerCase(Locale.US).contains(n)) return t;
        return null;
    }
}
