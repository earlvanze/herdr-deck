package app.herdrdeck;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** A saved herdr-deck server: display name, HTTPS base URL and bearer token. */
final class HostProfile {
    final String id;
    final String name;
    final String url;
    final String token;

    HostProfile(String id, String name, String url, String token) {
        this.id = id == null || id.isEmpty() ? UUID.randomUUID().toString() : id;
        this.url = normalizeUrl(url);
        this.name = name == null || name.trim().isEmpty() ? defaultName(this.url) : name.trim();
        this.token = token == null ? "" : token.trim();
    }

    boolean valid() {
        return url.startsWith("https://") && token.length() >= 24;
    }

    HostProfile withChanges(String newName, String newUrl, String newToken) {
        return new HostProfile(id, newName, newUrl, newToken == null || newToken.isEmpty() ? token : newToken);
    }

    static String normalizeUrl(String raw) {
        String u = raw == null ? "" : raw.trim();
        if (!u.isEmpty() && !u.contains("://")) u = "https://" + u;
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    /** "https://cyber.tail1234.ts.net:28742" → "cyber". */
    static String defaultName(String url) {
        try {
            String host = new URI(url).getHost();
            if (host == null || host.isEmpty()) return "host";
            int dot = host.indexOf('.');
            return dot > 0 && !Character.isDigit(host.charAt(0)) ? host.substring(0, dot) : host;
        } catch (Exception e) {
            return "host";
        }
    }

    JSONObject toJson() {
        JSONObject json = new JSONObject();
        try {
            json.put("id", id).put("name", name).put("url", url).put("token", token);
        } catch (JSONException ignored) {
            // constant keys
        }
        return json;
    }

    static String toJson(List<HostProfile> hosts) {
        JSONArray array = new JSONArray();
        for (HostProfile h : hosts) array.put(h.toJson());
        return array.toString();
    }

    static List<HostProfile> fromJson(String raw) {
        List<HostProfile> hosts = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return hosts;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.getJSONObject(i);
                hosts.add(new HostProfile(o.optString("id"), o.optString("name"), o.optString("url"), o.optString("token")));
            }
        } catch (JSONException ignored) {
            // corrupt store: start empty rather than crash
        }
        return hosts;
    }

    /** Insert or replace by URL (case-insensitive), keeping the existing id and name when not given. */
    static HostProfile upsert(List<HostProfile> hosts, String name, String url, String token) {
        String normalized = normalizeUrl(url);
        for (int i = 0; i < hosts.size(); i++) {
            HostProfile h = hosts.get(i);
            if (h.url.equalsIgnoreCase(normalized)) {
                HostProfile updated = h.withChanges(name == null || name.isEmpty() ? h.name : name, normalized, token);
                hosts.set(i, updated);
                return updated;
            }
        }
        HostProfile created = new HostProfile(null, name, normalized, token);
        hosts.add(created);
        return created;
    }

    static HostProfile find(List<HostProfile> hosts, String spokenOrId) {
        if (spokenOrId == null) return null;
        String n = spokenOrId.toLowerCase(Locale.US).trim();
        for (HostProfile h : hosts) if (h.id.equals(spokenOrId)) return h;
        for (HostProfile h : hosts) if (h.name.equalsIgnoreCase(n)) return h;
        for (HostProfile h : hosts) if (h.name.toLowerCase(Locale.US).startsWith(n)) return h;
        for (HostProfile h : hosts) if (h.url.toLowerCase(Locale.US).contains(n.replace(' ', '-'))) return h;
        return null;
    }
}
