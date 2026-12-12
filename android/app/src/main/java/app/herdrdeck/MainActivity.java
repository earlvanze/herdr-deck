package app.herdrdeck;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    static final String ACTION_COMPANION_INPUT = "app.herdrdeck.action.COMPANION_INPUT";
    private static final int BG = 0xFF0B0E13;
    private static final int PANEL = 0xFF131821;
    private static final int LINE = 0xFF232B38;
    private static final int TEXT = 0xFFE8EDF4;
    private static final int MUTED = 0xFF8B97A8;
    private static final String[][] KEYS = {
            {"Enter", "enter"}, {"Esc", "esc"}, {"Ctrl-C", "ctrl-c"}, {"↑", "up"}, {"↓", "down"},
            {"Tab", "tab"}, {"⇧Tab", "shift-tab"}, {"1", "1"}, {"2", "2"}, {"3", "3"}, {"y", "y"}, {"n", "n"},
    };

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService actions = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private DeckApi api;
    private List<HostProfile> hosts = new ArrayList<>();
    private HostProfile activeHost;
    private Button hostButton;

    private List<DeckTab> tabs = new ArrayList<>();
    private final Map<String, String> lastStatus = new HashMap<>();
    private String selectedTabId;
    private String output = "";
    private boolean connected;
    private int scrollBack;
    private String heard = "";
    private String toast = "";
    private long toastUntil;
    private boolean listening;
    private boolean resumed;
    private boolean pausedOnce;

    private LinearLayout tabStrip;
    private TextView outputView;
    private ScrollView outputScroll;
    private TextView headerName;
    private TextView headerMeta;
    private View connectionDot;
    private EditText input;
    private Button micButton;
    private Button hudButton;
    private TextView heardView;

    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady;
    private DisplayManager displayManager;
    private HudPresentation hud;
    private long lastTouchbarAt;
    private String lastTouchbarEvent = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("deck", MODE_PRIVATE);
        loadHosts();
        absorbProvisioning(getIntent());
        setContentView(buildUi());
        activateHost(activeHost, false);
        displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        displayManager.registerDisplayListener(displayListener, main);
        tts = new TextToSpeech(this, status -> ttsReady = status == TextToSpeech.SUCCESS);
        registerReceiver(touchbarReceiver, new IntentFilter(ACTION_COMPANION_INPUT), Context.RECEIVER_EXPORTED);
        poller.scheduleWithFixedDelay(this::pollState, 0, 2500, TimeUnit.MILLISECONDS);
        poller.scheduleWithFixedDelay(this::pollOutput, 400, 1200, TimeUnit.MILLISECONDS);
        if (activeHost == null || !api.configured()) main.post(() -> editHost(activeHost));
        main.post(this::syncHud);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (absorbProvisioning(intent)) {
            activateHost(activeHost, true);
        }
        if ("listen".equals(intent.getStringExtra("deckCommand"))) toggleListening();
    }

    /**
     * adb provisioning, adds or updates a host and makes it active:
     * am start -n app.herdrdeck/.MainActivity --es deckName work --es deckUrl https://… --es deckToken …
     */
    private boolean absorbProvisioning(Intent intent) {
        if (intent == null) return false;
        String url = intent.getStringExtra("deckUrl");
        String token = intent.getStringExtra("deckToken");
        String name = intent.getStringExtra("deckName");
        intent.removeExtra("deckToken");
        intent.removeExtra("deckUrl");
        intent.removeExtra("deckName");
        if (url == null || url.trim().isEmpty()) return false;
        activeHost = HostProfile.upsert(hosts, name, url, token);
        saveHosts();
        return true;
    }

    private void loadHosts() {
        hosts = HostProfile.fromJson(prefs.getString("hosts", ""));
        String legacyUrl = prefs.getString("url", "");
        if (hosts.isEmpty() && !legacyUrl.isEmpty()) {
            HostProfile.upsert(hosts, null, legacyUrl, prefs.getString("token", ""));
            prefs.edit().remove("url").remove("token").apply();
        }
        activeHost = HostProfile.find(hosts, prefs.getString("activeHost", ""));
        if (activeHost == null && !hosts.isEmpty()) activeHost = hosts.get(0);
        String legacyTab = prefs.getString("selectedTab", null);
        if (legacyTab != null && activeHost != null) {
            prefs.edit().putString("selectedTab:" + activeHost.id, legacyTab).remove("selectedTab").apply();
        }
        saveHosts();
    }

    private void saveHosts() {
        prefs.edit()
                .putString("hosts", HostProfile.toJson(hosts))
                .putString("activeHost", activeHost == null ? "" : activeHost.id)
                .apply();
    }

    /** Point every poller at a host; per-host tab selection is remembered. */
    private void activateHost(HostProfile host, boolean announce) {
        activeHost = host;
        saveHosts();
        api = host == null ? new DeckApi("", "") : new DeckApi(host.url, host.token);
        tabs = new ArrayList<>();
        lastStatus.clear();
        output = "";
        scrollBack = 0;
        connected = false;
        selectedTabId = host == null ? null : prefs.getString("selectedTab:" + host.id, null);
        if (outputView != null) outputView.setText("");
        if (hostButton != null) hostButton.setText((host == null ? "no host" : host.name) + " ▾");
        if (outputView != null) {
            renderTabs();
            renderHud();
        }
        if (announce && host != null) {
            showToast("Host: " + host.name);
            speak(host.name);
        }
        poller.execute(this::pollState);
    }

    private void cycleHost(int delta) {
        if (hosts.size() < 2) {
            showHostPicker();
            return;
        }
        int index = Math.max(0, hosts.indexOf(activeHost));
        activateHost(hosts.get(((index + delta) % hosts.size() + hosts.size()) % hosts.size()), true);
    }

    private void showHostPicker() {
        String[] items = new String[hosts.size() + 1];
        for (int i = 0; i < hosts.size(); i++) {
            HostProfile h = hosts.get(i);
            items[i] = (h == activeHost ? "● " : "   ") + h.name + "   " + h.url.replace("https://", "");
        }
        items[hosts.size()] = "+ Add host";
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Hosts")
                .setItems(items, (d, which) -> {
                    if (which == hosts.size()) editHost(null);
                    else activateHost(hosts.get(which), true);
                })
                .setNeutralButton("Edit current", (d, w) -> editHost(activeHost))
                .setNegativeButton("Close", null)
                .show();
    }

    private void editHost(HostProfile existing) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(8));
        EditText name = field("Name (e.g. cyber, mac-mini)", existing == null ? "" : existing.name, false);
        EditText url = field("https://host.tailnet.ts.net:28742", existing == null ? "" : existing.url, false);
        EditText token = field(existing == null ? "Access token" : "Access token (blank = keep)", "", true);
        box.addView(name);
        box.addView(url);
        box.addView(token);
        AlertDialog.Builder builder = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(existing == null ? "Add host" : "Edit " + existing.name)
                .setView(box)
                .setPositiveButton("Save & use", (d, w) -> {
                    String u = url.getText().toString();
                    if (HostProfile.normalizeUrl(u).isEmpty()) {
                        showToast("URL required");
                        return;
                    }
                    HostProfile saved;
                    if (existing != null) {
                        saved = existing.withChanges(name.getText().toString(), u, token.getText().toString());
                        hosts.set(hosts.indexOf(existing), saved);
                    } else {
                        saved = HostProfile.upsert(hosts, name.getText().toString(), u, token.getText().toString());
                    }
                    if (!saved.valid()) showToast("Needs an https:// URL and a token of 24+ characters");
                    activateHost(saved, true);
                })
                .setNegativeButton("Cancel", null);
        if (existing != null) {
            builder.setNeutralButton("Delete", (d, w) -> {
                hosts.remove(existing);
                activateHost(hosts.isEmpty() ? null : hosts.get(0), true);
            });
        }
        builder.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        // Another app's Presentation may have covered the glasses while we were
        // in the background; re-creating ours brings it back to the front.
        if (hud != null && pausedOnce) {
            hud.dismiss();
            hud = null;
        }
        if (hud == null && prefs.getBoolean("hud", true)) syncHud();
        poller.execute(this::pollOutput);
    }

    @Override
    protected void onPause() {
        resumed = false;
        pausedOnce = true;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        poller.shutdownNow();
        actions.shutdownNow();
        try {
            unregisterReceiver(touchbarReceiver);
        } catch (IllegalArgumentException ignored) {
            // not registered
        }
        displayManager.unregisterDisplayListener(displayListener);
        if (recognizer != null) recognizer.destroy();
        if (tts != null) tts.shutdown();
        if (hud != null) hud.dismiss();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- UI

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);

        LinearLayout top = row();
        top.setPadding(dp(14), dp(8), dp(10), dp(8));
        connectionDot = new View(this);
        connectionDot.setBackground(circle(0xFFF0B85A));
        top.addView(connectionDot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        headerText.setPadding(dp(10), 0, 0, 0);
        headerName = label("herdr deck", 18, TEXT, true);
        headerMeta = label("", 12, MUTED, false);
        headerMeta.setSingleLine(true);
        headerText.addView(headerName);
        headerText.addView(headerMeta);
        top.addView(headerText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        hostButton = smallButton("host ▾", v -> showHostPicker());
        hostButton.setOnLongClickListener(v -> {
            cycleHost(1);
            return true;
        });
        top.addView(hostButton);
        hudButton = smallButton("HUD", v -> toggleHud());
        top.addView(hudButton);
        top.addView(smallButton("A−", v -> adjustFont(-0.1f)));
        top.addView(smallButton("A+", v -> adjustFont(0.1f)));
        top.addView(smallButton("⚙", v -> showSettings()));
        root.addView(top);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabStrip = row();
        tabStrip.setPadding(dp(10), 0, dp(10), dp(6));
        tabScroll.addView(tabStrip);
        root.addView(tabScroll);

        outputScroll = new ScrollView(this);
        outputScroll.setBackgroundColor(0xFF07090D);
        outputView = label("", 13, TEXT, false);
        outputView.setTypeface(Typeface.MONOSPACE);
        outputView.setTextIsSelectable(true);
        outputView.setPadding(dp(12), dp(10), dp(12), dp(10));
        outputScroll.addView(outputView);
        root.addView(outputScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        HorizontalScrollView keyScroll = new HorizontalScrollView(this);
        keyScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout keys = row();
        keys.setPadding(dp(10), dp(6), dp(10), dp(4));
        for (String[] key : KEYS) {
            String k = key[1];
            Button b = smallButton(key[0], v -> sendKeys(k));
            b.setTypeface(Typeface.MONOSPACE);
            keys.addView(b);
        }
        keyScroll.addView(keys);
        root.addView(keyScroll);

        heardView = label("", 12, MUTED, false);
        heardView.setPadding(dp(14), 0, dp(14), 0);
        heardView.setSingleLine(true);
        root.addView(heardView);

        LinearLayout composer = row();
        composer.setPadding(dp(10), dp(6), dp(10), dp(10));
        micButton = new Button(this);
        micButton.setText("🎙");
        micButton.setTextSize(22);
        micButton.setBackground(circle(0xFF1B2230));
        micButton.setOnClickListener(v -> toggleListening());
        composer.addView(micButton, new LinearLayout.LayoutParams(dp(60), dp(60)));
        input = new EditText(this);
        input.setHint("Message selected agent · “tell taxes to …”");
        input.setHintTextColor(MUTED);
        input.setTextColor(TEXT);
        input.setTextSize(15);
        input.setMaxLines(6);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setBackground(rounded(PANEL, LINE, 12));
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        inputParams.setMargins(dp(8), 0, dp(8), 0);
        composer.addView(input, inputParams);
        Button send = new Button(this);
        send.setText("Send");
        send.setAllCaps(false);
        send.setTextColor(0xFFFFFFFF);
        send.setBackground(rounded(0xFF1F6FEB, 0xFF1F6FEB, 12));
        send.setOnClickListener(v -> submitTyped());
        composer.addView(send, new LinearLayout.LayoutParams(dp(76), dp(52)));
        root.addView(composer);
        return root;
    }

    private void renderTabs() {
        tabStrip.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            DeckTab t = tabs.get(i);
            boolean selected = t.tabId.equals(selectedTabId);
            TextView chip = label("● " + t.label, 14, selected ? TEXT : MUTED, selected);
            chip.setPadding(dp(12), dp(8), dp(14), dp(8));
            chip.setBackground(rounded(selected ? 0xFF14202E : PANEL, selected ? 0xFF42C8E8 : LINE, 18));
            android.text.SpannableString span = new android.text.SpannableString(chip.getText());
            span.setSpan(new android.text.style.ForegroundColorSpan(statusColor(t.status)), 0, 1, 0);
            chip.setText(span);
            chip.setOnClickListener(v -> select(t.tabId));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
            p.setMargins(0, 0, dp(6), 0);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            tabStrip.addView(chip, p);
        }
        DeckTab sel = selected();
        headerName.setText(sel == null ? "herdr deck" : sel.label);
        headerMeta.setText(sel == null ? summary() : sel.status + " · " + (sel.agent == null ? "shell" : sel.agent)
                + (sel.title.isEmpty() ? "" : " · " + sel.title));
        connectionDot.setBackground(circle(connected ? 0xFF65D69A : 0xFFF0B85A));
        hudButton.setText(hud != null ? "HUD ●" : "HUD");
    }

    private void renderOutput(boolean changed) {
        if (changed) {
            boolean atBottom = outputScroll.getChildAt(0).getBottom()
                    - (outputScroll.getHeight() + outputScroll.getScrollY()) < dp(60);
            outputView.setText(output);
            if (atBottom) outputScroll.post(() -> outputScroll.fullScroll(View.FOCUS_DOWN));
        }
        renderHud();
    }

    private void renderHud() {
        if (hud == null) return;
        HudPresentation.Frame f = new HudPresentation.Frame();
        f.tabs = tabs;
        f.selectedTabId = selectedTabId;
        f.hostName = activeHost == null ? "" : activeHost.name;
        f.hostCount = hosts.size();
        f.output = output;
        f.heard = heard;
        f.listening = listening;
        f.connected = connected;
        f.toast = SystemClock.uptimeMillis() < toastUntil ? toast : "";
        f.scrollBack = scrollBack;
        f.fontScale = prefs.getFloat("fontScale", 1f);
        f.contentPercent = prefs.getInt("contentPercent", 92);
        hud.render(f);
    }

    private void showToast(String message) {
        toast = message;
        toastUntil = SystemClock.uptimeMillis() + 4000;
        heardView.setText(message);
        renderHud();
        main.postDelayed(this::renderHud, 4100);
    }

    // ---------------------------------------------------------------- data

    private void pollState() {
        if (!api.configured()) return;
        DeckApi current = api;
        try {
            List<DeckTab> next = current.state();
            main.post(() -> {
                if (current == api) applyState(next, true);
            });
        } catch (Exception e) {
            main.post(() -> {
                if (current != api) return;
                boolean wasConnected = connected;
                connected = false;
                if (wasConnected || e instanceof DeckApi.ApiException) showToast(errorText(e));
                renderTabs();
                renderHud();
            });
        }
    }

    private void applyState(List<DeckTab> next, boolean ok) {
        connected = ok;
        for (DeckTab t : next) {
            String prev = lastStatus.get(t.tabId);
            if (prev != null && !prev.equals(t.status) && prefs.getBoolean("speak", true)) {
                if (prev.equals("working") && (t.status.equals("idle") || t.status.equals("done"))) {
                    speak(t.label + " finished");
                } else if (t.status.equals("blocked")) {
                    speak(t.label + " needs approval");
                }
            }
            lastStatus.put(t.tabId, t.status);
        }
        tabs = next;
        if (selected() == null && !tabs.isEmpty()) {
            DeckTab pick = null;
            for (DeckTab t : tabs) if (t.hasAgent()) { pick = t; break; }
            select((pick == null ? tabs.get(0) : pick).tabId);
            return;
        }
        renderTabs();
        renderHud();
    }

    private void pollOutput() {
        DeckTab sel = selected();
        if (sel == null || sel.paneId == null || !api.configured()) return;
        if (!resumed && hud == null) return;
        try {
            String text = api.read(sel.paneId, 400);
            String tabId = sel.tabId;
            main.post(() -> {
                if (!tabId.equals(selectedTabId)) return;
                boolean changed = !text.equals(output);
                output = text;
                renderOutput(changed);
            });
        } catch (Exception ignored) {
            // state poll reports connectivity
        }
    }

    private DeckTab selected() {
        for (DeckTab t : tabs) if (t.tabId.equals(selectedTabId)) return t;
        return null;
    }

    private void select(String tabId) {
        selectedTabId = tabId;
        if (activeHost != null) prefs.edit().putString("selectedTab:" + activeHost.id, tabId).apply();
        output = "";
        scrollBack = 0;
        outputView.setText("");
        renderTabs();
        renderHud();
        poller.execute(this::pollOutput);
    }

    private void cycleTab(int delta) {
        if (tabs.isEmpty()) return;
        int index = 0;
        for (int i = 0; i < tabs.size(); i++) if (tabs.get(i).tabId.equals(selectedTabId)) index = i;
        DeckTab next = tabs.get(((index + delta) % tabs.size() + tabs.size()) % tabs.size());
        select(next.tabId);
        showToast(next.label);
    }

    // ---------------------------------------------------------------- actions

    private void submitTyped() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        input.setText("");
        if (text.startsWith("/")) handleUtterance(text.substring(1));
        else sendPrompt(selected(), text);
    }

    private void sendPrompt(DeckTab tab, String text) {
        if (tab == null || tab.paneId == null) {
            showToast("No pane selected");
            return;
        }
        String pane = tab.paneId;
        boolean agent = tab.hasAgent();
        String label = tab.label;
        actions.execute(() -> {
            try {
                if (agent) api.prompt(pane, text);
                else api.sendText(pane, text, true);
                main.post(() -> {
                    showToast("→ " + label + ": " + text);
                    scrollBack = 0;
                    poller.schedule(this::pollOutput, 400, TimeUnit.MILLISECONDS);
                    poller.schedule(this::pollState, 800, TimeUnit.MILLISECONDS);
                });
            } catch (Exception e) {
                main.post(() -> showToast(errorText(e)));
            }
        });
    }

    private void sendKeys(String... keys) {
        DeckTab sel = selected();
        if (sel == null || sel.paneId == null) return;
        String pane = sel.paneId;
        actions.execute(() -> {
            try {
                api.keys(pane, keys);
                poller.schedule(this::pollOutput, 250, TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                main.post(() -> showToast(errorText(e)));
            }
        });
    }

    private void createSession(String kind, String label, String cwd) {
        showToast("Starting " + kind + "…");
        actions.execute(() -> {
            try {
                JSONObject result = api.newSession(kind, label, cwd);
                String pane = result == null ? null : result.optString("pane_id", null);
                String name = result == null ? kind : result.optString("name", kind);
                List<DeckTab> next = api.state();
                main.post(() -> {
                    applyState(next, true);
                    for (DeckTab t : tabs) if (t.paneId != null && t.paneId.equals(pane)) select(t.tabId);
                    speak(kind + " " + name + " ready");
                    showToast(kind + " " + name + " ready");
                });
            } catch (Exception e) {
                main.post(() -> showToast(errorText(e)));
            }
        });
    }

    private void handleUtterance(String raw) {
        VoiceGrammar.Command c = VoiceGrammar.parse(raw);
        switch (c.kind) {
            case HOST: {
                HostProfile h = HostProfile.find(hosts, c.target);
                if (h != null) activateHost(h, true); else speak("no host " + c.target);
                break;
            }
            case SWITCH: {
                DeckTab t = DeckTab.find(tabs, c.target);
                if (t != null) { select(t.tabId); speak(t.label); } else speak("no tab " + c.target);
                break;
            }
            case TELL: {
                DeckTab t = DeckTab.find(tabs, c.target);
                if (t != null) sendPrompt(t, c.text); else speak("no tab " + c.target);
                break;
            }
            case PRESS:
                sendKeys(c.text);
                showToast("key " + c.text);
                break;
            case NEW_SESSION:
                createSession(c.target, c.text, "");
                break;
            case STATUS:
                speak(statusSentence());
                showToast(summary());
                break;
            case READ_BACK:
                speak(readBack());
                break;
            case NEXT_TAB:
                cycleTab(1);
                break;
            case PREVIOUS_TAB:
                cycleTab(-1);
                break;
            case HUD_BIGGER:
                adjustFont(0.1f);
                break;
            case HUD_SMALLER:
                adjustFont(-0.1f);
                break;
            case DICTATE:
            default:
                if (prefs.getBoolean("autoSend", false)) {
                    sendPrompt(selected(), c.text);
                } else {
                    input.setText(c.text);
                    input.setSelection(input.getText().length());
                    showToast("Heard: " + c.text + " — tap Send");
                }
        }
    }

    private String summary() {
        int working = 0, blocked = 0, idle = 0;
        for (DeckTab t : tabs) {
            if (t.status.equals("working")) working++;
            else if (t.status.equals("blocked")) blocked++;
            else idle++;
        }
        return working + " working · " + blocked + " blocked · " + idle + " idle";
    }

    private String statusSentence() {
        List<String> working = new ArrayList<>();
        List<String> blocked = new ArrayList<>();
        for (DeckTab t : tabs) {
            if (t.status.equals("working")) working.add(t.label);
            if (t.status.equals("blocked")) blocked.add(t.label);
        }
        return working.size() + " working" + (working.isEmpty() ? "" : ": " + String.join(", ", working)) + ". "
                + (blocked.isEmpty() ? "None blocked." : blocked.size() + " need approval: " + String.join(", ", blocked) + ".");
    }

    private String readBack() {
        List<String> lines = HudText.wrap(output, 400);
        StringBuilder out = new StringBuilder();
        int taken = 0;
        for (int i = lines.size() - 1; i >= 0 && taken < 6; i--) {
            String l = lines.get(i).trim();
            if (l.isEmpty() || l.startsWith("─") || l.startsWith("❯") || l.contains("auto mode")) continue;
            out.insert(0, l + ". ");
            taken++;
        }
        return out.length() == 0 ? "Nothing to read" : out.toString();
    }

    private void adjustFont(float delta) {
        float next = Math.max(0.7f, Math.min(1.8f, prefs.getFloat("fontScale", 1f) + delta));
        prefs.edit().putFloat("fontScale", next).apply();
        outputView.setTextSize(13 * next);
        showToast("Text " + Math.round(next * 100) + "%");
    }

    // ---------------------------------------------------------------- voice

    private void toggleListening() {
        if (listening) {
            if (recognizer != null) recognizer.stopListening();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 7);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showToast("No speech recognizer installed");
            return;
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(listener);
        }
        if (tts != null) tts.stop();
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L);
        heard = "";
        listening = true;
        micButton.setBackground(circle(0xFFFF6B6B));
        renderHud();
        recognizer.startListening(intent);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == 7 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) toggleListening();
    }

    private final RecognitionListener listener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) { android.util.Log.i("HerdrDeck", "ready for speech"); }
        @Override public void onBeginningOfSpeech() {}
        @Override public void onRmsChanged(float rmsdB) {}
        @Override public void onBufferReceived(byte[] buffer) {}
        @Override public void onEndOfSpeech() {}
        @Override public void onEvent(int eventType, Bundle params) {}

        @Override
        public void onError(int error) {
            android.util.Log.i("HerdrDeck", "recognizer error " + error);
            stopListeningUi();
            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                showToast("Didn't catch that");
            } else if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_AUDIO) {
                showToast("Mic is in use by another app");
            } else if (error != SpeechRecognizer.ERROR_CLIENT) {
                showToast("Mic error " + error);
            }
        }

        @Override
        public void onPartialResults(Bundle partial) {
            ArrayList<String> r = partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (r != null && !r.isEmpty()) {
                heard = r.get(0);
                heardView.setText("🎙 " + heard);
                renderHud();
            }
        }

        @Override
        public void onResults(Bundle results) {
            stopListeningUi();
            ArrayList<String> r = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (r != null && !r.isEmpty() && !r.get(0).trim().isEmpty()) handleUtterance(r.get(0));
        }
    };

    private void stopListeningUi() {
        listening = false;
        micButton.setBackground(circle(0xFF1B2230));
        renderHud();
    }

    private void speak(String text) {
        if (!ttsReady || text == null || text.isEmpty()) return;
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, "deck-" + SystemClock.uptimeMillis());
    }

    // ---------------------------------------------------------------- HUD

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int displayId) { syncHud(); }
        @Override public void onDisplayRemoved(int displayId) { syncHud(); }
        @Override public void onDisplayChanged(int displayId) {}
    };

    private Display hudDisplay() {
        Display[] displays = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        for (Display d : displays) if (d.getDisplayId() != Display.DEFAULT_DISPLAY) return d;
        return null;
    }

    private void syncHud() {
        boolean wanted = prefs.getBoolean("hud", true);
        Display display = wanted ? hudDisplay() : null;
        if (hud != null && (display == null || hud.getDisplay().getDisplayId() != display.getDisplayId())) {
            hud.dismiss();
            hud = null;
        }
        if (display != null && hud == null) {
            hud = new HudPresentation(this, display);
            try {
                hud.show();
                showToast("HUD on " + display.getName());
            } catch (WindowManager.InvalidDisplayException e) {
                hud = null;
            }
        }
        renderTabs();
        renderHud();
    }

    private void toggleHud() {
        boolean next = !(hud != null);
        prefs.edit().putBoolean("hud", next).apply();
        if (next && hudDisplay() == null) showToast("No external display connected");
        syncHud();
    }

    private void scrollHud(int lines) {
        int rows = hud == null ? 20 : hud.outputRows();
        int cols = hud == null ? 100 : hud.outputColumns();
        int max = HudText.maxScrollBack(HudText.wrap(output, cols).size(), rows);
        scrollBack = Math.max(0, Math.min(max, scrollBack + lines));
        renderHud();
    }

    // ---------------------------------------------------------------- input

    /** M1 touchbar gestures relayed by AirVision Companion (Android events routing). */
    private final BroadcastReceiver touchbarReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String event = intent.getStringExtra("event");
            String phase = intent.getStringExtra("phase");
            android.util.Log.i("HerdrDeck", "touchbar " + event + " " + phase);
            if (event == null) return;
            long now = SystemClock.uptimeMillis();
            if (event.equals(lastTouchbarEvent) && now - lastTouchbarAt < 300) return;
            lastTouchbarEvent = event;
            lastTouchbarAt = now;
            boolean press = phase == null || phase.equals("press");
            switch (event) {
                case "one_click": if (press) toggleListening(); break;
                case "double_click": if (press) cycleTab(1); break;
                case "long_click": if (press) { speak(statusSentence()); showToast(summary()); } break;
                case "two_finger_click": if (press) sendKeys("enter"); break;
                case "two_finger_long_click": if (press) sendKeys("esc"); break;
                case "slide_forward": scrollHud(-3); break;
                case "slide_backward": scrollHud(3); break;
                case "long_press_slide_forward": cycleTab(1); break;
                case "long_press_slide_backward": cycleTab(-1); break;
                default: break;
            }
        }
    };

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (event.isAltPressed() && code == KeyEvent.KEYCODE_M) { toggleListening(); return true; }
            if (event.isAltPressed() && code == KeyEvent.KEYCODE_H) { showHostPicker(); return true; }
            if (event.isAltPressed() && event.isShiftPressed() && code == KeyEvent.KEYCODE_DPAD_RIGHT) { cycleHost(1); return true; }
            if (event.isAltPressed() && event.isShiftPressed() && code == KeyEvent.KEYCODE_DPAD_LEFT) { cycleHost(-1); return true; }
            if (event.isAltPressed() && code >= KeyEvent.KEYCODE_1 && code <= KeyEvent.KEYCODE_9) {
                int i = code - KeyEvent.KEYCODE_1;
                if (i < tabs.size()) select(tabs.get(i).tabId);
                return true;
            }
            if (event.isAltPressed() && code == KeyEvent.KEYCODE_DPAD_RIGHT) { cycleTab(1); return true; }
            if (event.isAltPressed() && code == KeyEvent.KEYCODE_DPAD_LEFT) { cycleTab(-1); return true; }
            if (code == KeyEvent.KEYCODE_PAGE_UP) { scrollHud(10); return true; }
            if (code == KeyEvent.KEYCODE_PAGE_DOWN) { scrollHud(-10); return true; }
            if (code == KeyEvent.KEYCODE_HEADSETHOOK || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                toggleListening();
                return true;
            }
            if (code == KeyEvent.KEYCODE_ENTER && !event.isShiftPressed() && input.hasFocus()) {
                submitTyped();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    // ---------------------------------------------------------------- settings

    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(8));
        Button hostsButton = smallButton("Hosts (" + hosts.size() + ")…", v -> showHostPicker());
        box.addView(hostsButton);
        CheckBox speakBox = check("Speak when agents finish or need approval", prefs.getBoolean("speak", true));
        CheckBox autoSend = check("Send dictation immediately", prefs.getBoolean("autoSend", false));
        box.addView(speakBox);
        box.addView(autoSend);
        TextView sizeLabel = label("HUD size " + prefs.getInt("contentPercent", 92) + "%", 14, TEXT, false);
        box.addView(sizeLabel);
        SeekBar size = new SeekBar(this);
        size.setMin(60);
        size.setMax(100);
        size.setProgress(prefs.getInt("contentPercent", 92));
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                sizeLabel.setText("HUD size " + p + "%");
                prefs.edit().putInt("contentPercent", p).apply();
                renderHud();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        box.addView(size);

        box.addView(label("New session", 15, TEXT, true));
        Spinner kind = new Spinner(this);
        kind.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"claude", "codex"}));
        box.addView(kind);
        EditText newLabel = field("Tab name", "", false);
        EditText cwd = field("Folder (default home)", "", false);
        box.addView(newLabel);
        box.addView(cwd);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("herdr deck")
                .setView(scroll)
                .setPositiveButton("Save", (d, w) -> {
                    prefs.edit()
                            .putBoolean("speak", speakBox.isChecked())
                            .putBoolean("autoSend", autoSend.isChecked())
                            .apply();
                })
                .setNeutralButton("Start session", (d, w) -> createSession(
                        String.valueOf(kind.getSelectedItem()), newLabel.getText().toString(), cwd.getText().toString()))
                .setNegativeButton("Close", null)
                .show();
    }

    // ---------------------------------------------------------------- helpers

    private String errorText(Exception e) {
        if (e instanceof DeckApi.ApiException && ((DeckApi.ApiException) e).status == 401) {
            return "Token rejected by " + (activeHost == null ? "host" : activeHost.name) + ": tap the host button, then Edit current";
        }
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m.length() > 160 ? m.substring(0, 160) : m;
    }

    private static int statusColor(String status) {
        switch (status) {
            case "working": return 0xFF42C8E8;
            case "blocked": return 0xFFF0B85A;
            case "done": return 0xFFB49CFF;
            case "idle": return 0xFF65D69A;
            default: return MUTED;
        }
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView label(String text, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button smallButton(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setTextSize(14);
        b.setMinWidth(dp(48));
        b.setMinimumWidth(dp(48));
        b.setBackground(rounded(0xFF1B2230, LINE, 8));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        p.setMargins(dp(4), 0, dp(4), 0);
        b.setLayoutParams(p);
        b.setPadding(dp(12), 0, dp(12), 0);
        return b;
    }

    private EditText field(String hint, String value, boolean secret) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    private CheckBox check(String text, boolean checked) {
        CheckBox c = new CheckBox(this);
        c.setText(text);
        c.setChecked(checked);
        return c;
    }

    private GradientDrawable rounded(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private GradientDrawable circle(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        return d;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
