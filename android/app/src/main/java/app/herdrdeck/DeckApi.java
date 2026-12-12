package app.herdrdeck;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Blocking client for the herdr-deck server; call off the main thread. */
final class DeckApi {
    static final class ApiException extends Exception {
        final int status;

        ApiException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private final String baseUrl;
    private final String token;

    DeckApi(String baseUrl, String token) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        this.baseUrl = base;
        this.token = token == null ? "" : token.trim();
    }

    boolean configured() {
        return baseUrl.startsWith("https://") && token.length() >= 24;
    }

    boolean ping() throws IOException, ApiException {
        return request("GET", "/api/ping", null).optBoolean("auth", false);
    }

    List<DeckTab> state() throws IOException, ApiException {
        try {
            return DeckTab.parseState(request("GET", "/api/state", null));
        } catch (JSONException e) {
            throw new ApiException(0, "bad state payload");
        }
    }

    String read(String paneId, int lines) throws IOException, ApiException {
        return request("GET", "/api/read?pane=" + URLEncoder.encode(paneId, "UTF-8") + "&lines=" + lines, null)
                .optString("text", "");
    }

    void prompt(String paneId, String text) throws IOException, ApiException {
        post("/api/prompt", obj("pane", paneId, "text", text));
    }

    void sendText(String paneId, String text, boolean enter) throws IOException, ApiException {
        JSONObject body = obj("pane", paneId, "text", text);
        put(body, "enter", enter);
        post("/api/text", body);
    }

    void keys(String paneId, String... keys) throws IOException, ApiException {
        JSONObject body = obj("pane", paneId);
        JSONArray array = new JSONArray();
        for (String key : keys) array.put(key);
        put(body, "keys", array);
        post("/api/keys", body);
    }

    JSONObject newSession(String kind, String label, String cwd) throws IOException, ApiException {
        return post("/api/new", obj("kind", kind, "label", label, "cwd", cwd)).optJSONObject("result");
    }

    void focus(String paneId) throws IOException, ApiException {
        post("/api/focus", obj("pane", paneId));
    }

    private JSONObject post(String path, JSONObject body) throws IOException, ApiException {
        return request("POST", path, body);
    }

    private JSONObject request(String method, String path, JSONObject body) throws IOException, ApiException {
        HttpURLConnection connection = (HttpURLConnection) new URL(baseUrl + path).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(method.equals("POST") && path.equals("/api/new") ? 90000 : 15000);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setRequestProperty("Accept", "application/json");
        if (body != null) {
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(bytes);
            }
        }
        int status = connection.getResponseCode();
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String text = stream == null ? "" : readAll(stream);
        connection.disconnect();
        JSONObject json;
        try {
            json = text.isEmpty() ? new JSONObject() : new JSONObject(text);
        } catch (JSONException e) {
            throw new ApiException(status, "HTTP " + status);
        }
        if (status >= 400) throw new ApiException(status, json.optString("error", "HTTP " + status));
        return json;
    }

    private static String readAll(InputStream stream) throws IOException {
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            int count;
            while ((count = in.read(buffer)) > 0) out.write(buffer, 0, count);
            return out.toString("UTF-8");
        }
    }

    private static JSONObject obj(String... pairs) {
        JSONObject json = new JSONObject();
        for (int i = 0; i + 1 < pairs.length; i += 2) put(json, pairs[i], pairs[i + 1]);
        return json;
    }

    private static void put(JSONObject json, String key, Object value) {
        try {
            json.put(key, value);
        } catch (JSONException ignored) {
            // keys are constant strings; put cannot fail
        }
    }
}
