package app.herdrdeck;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Display;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Full-screen HUD on an external display (AirVision M1, XREAL, VITURE, Rokid,
 * any USB-C/DP glasses). Black is transparent on birdbath optics, so the
 * layout uses a black field, soft text, and a safe inset away from the
 * blurry lens edges.
 */
final class HudPresentation extends Presentation {
    static final class Frame {
        List<DeckTab> tabs = new ArrayList<>();
        String selectedTabId;
        String hostName = "";
        int hostCount = 1;
        String output = "";
        String heard = "";
        String toast = "";
        boolean listening;
        boolean connected;
        int scrollBack;
        float fontScale = 1f;
        int contentPercent = 92;
    }

    private HudView view;
    private Frame frame = new Frame();

    HudPresentation(Context context, Display display) {
        super(context, display);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            window.setBackgroundDrawableResource(android.R.color.black);
        }
        view = new HudView(getContext());
        view.frame = frame;
        setContentView(view);
    }

    void render(Frame next) {
        frame = next;
        if (view != null) {
            view.frame = next;
            view.invalidate();
        }
    }

    /** Rows of output that fit at the current scale; used to clamp scrollback. */
    int outputRows() {
        return view == null ? 20 : view.lastRows;
    }

    int outputColumns() {
        return view == null ? 100 : view.lastColumns;
    }

    private static final class HudView extends View {
        private static final int TEXT = 0xFFE6EEF8;
        private static final int MUTED = 0xFF7F8EA3;
        private static final int CYAN = 0xFF42C8E8;
        private static final int GREEN = 0xFF65D69A;
        private static final int AMBER = 0xFFF0B85A;
        private static final int VIOLET = 0xFFB49CFF;
        private static final int RED = 0xFFFF6B6B;

        Frame frame = new Frame();
        int lastRows = 20;
        int lastColumns = 100;
        private final Paint mono = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sans = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

        HudView(Context context) {
            super(context);
            mono.setTypeface(Typeface.MONOSPACE);
            sans.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            stroke.setStyle(Paint.Style.STROKE);
            setBackgroundColor(0xFF000000);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(0xFF000000);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;
            float scale = Math.max(0.5f, Math.min(1f, frame.contentPercent / 100f));
            float insetX = w * (1f - scale) / 2f + w * 0.04f;
            float insetY = h * (1f - scale) / 2f + h * 0.05f;
            RectF area = new RectF(insetX, insetY, w - insetX, h - insetY);
            float unit = area.height() / 30f;

            float chipBottom = drawTabs(canvas, area, unit);
            float footerHeight = unit * 2.6f;
            RectF out = new RectF(area.left, chipBottom + unit * 0.8f, area.right, area.bottom - footerHeight - unit * 0.4f);
            drawOutput(canvas, out, unit);
            drawFooter(canvas, new RectF(area.left, area.bottom - footerHeight, area.right, area.bottom), unit);
        }

        private float drawTabs(Canvas canvas, RectF area, float unit) {
            float x = area.left;
            float y = area.top;
            float chipH = unit * 2.2f;
            sans.setTextSize(unit * 1.15f * frame.fontScale);
            sans.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            for (DeckTab tab : frame.tabs) {
                String label = tab.label;
                float textW = sans.measureText(label);
                float chipW = textW + unit * 2.6f;
                if (x + chipW > area.right) {
                    x = area.left;
                    y += chipH + unit * 0.5f;
                    if (y + chipH > area.top + chipH * 2.2f) break; // max two chip rows
                }
                boolean selected = tab.tabId.equals(frame.selectedTabId);
                RectF chip = new RectF(x, y, x + chipW, y + chipH);
                if (selected) {
                    fill.setColor(0xFF14202E);
                    canvas.drawRoundRect(chip, chipH / 2f, chipH / 2f, fill);
                    stroke.setColor(CYAN);
                    stroke.setStrokeWidth(Math.max(2f, unit * 0.12f));
                    canvas.drawRoundRect(chip, chipH / 2f, chipH / 2f, stroke);
                }
                fill.setColor(statusColor(tab.status));
                canvas.drawCircle(x + unit * 1.0f, y + chipH / 2f, unit * 0.42f, fill);
                sans.setColor(selected ? TEXT : MUTED);
                canvas.drawText(label, x + unit * 1.8f, y + chipH * 0.68f, sans);
                x += chipW + unit * 0.5f;
            }
            return y + chipH;
        }

        private void drawOutput(Canvas canvas, RectF out, float unit) {
            DeckTab selected = null;
            for (DeckTab t : frame.tabs) if (t.tabId.equals(frame.selectedTabId)) selected = t;
            sans.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            sans.setTextSize(unit * 1.5f * frame.fontScale);
            sans.setColor(TEXT);
            String header = selected == null ? "No tab selected" : selected.label;
            canvas.drawText(header, out.left, out.top + sans.getTextSize(), sans);
            float headerW = sans.measureText(header);
            if (selected != null) {
                sans.setTextSize(unit * 1.0f * frame.fontScale);
                sans.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
                sans.setColor(statusColor(selected.status));
                String meta = selected.status + (selected.agent == null ? "" : "  ·  " + selected.agent)
                        + (selected.title.isEmpty() ? "" : "  ·  " + selected.title);
                canvas.drawText(ellipsize(meta, out.width() - headerW - unit * 2f, sans),
                        out.left + headerW + unit * 1.2f, out.top + unit * 1.5f * frame.fontScale, sans);
            }
            float textTop = out.top + unit * 2.6f * frame.fontScale;
            mono.setTextSize(unit * 0.95f * frame.fontScale);
            float lineH = mono.getTextSize() * 1.22f;
            float charW = mono.measureText("M");
            int columns = Math.max(20, (int) (out.width() / charW));
            int rows = Math.max(3, (int) ((out.bottom - textTop) / lineH));
            lastColumns = columns;
            lastRows = rows;
            List<String> lines = HudText.window(HudText.wrap(frame.output, columns), rows, frame.scrollBack);
            float baseline = textTop + mono.getTextSize();
            for (String line : lines) {
                mono.setColor(lineColor(line));
                canvas.drawText(line, out.left, baseline, mono);
                baseline += lineH;
            }
            if (frame.scrollBack > 0) {
                sans.setTextSize(unit * 0.9f);
                sans.setColor(AMBER);
                String tag = "↑ " + frame.scrollBack + " lines";
                canvas.drawText(tag, out.right - sans.measureText(tag), textTop - unit * 0.3f, sans);
            }
        }

        private void drawFooter(Canvas canvas, RectF footer, float unit) {
            stroke.setColor(0xFF1E2733);
            stroke.setStrokeWidth(Math.max(1f, unit * 0.06f));
            canvas.drawLine(footer.left, footer.top, footer.right, footer.top, stroke);
            float cy = footer.centerY() + unit * 0.2f;
            fill.setColor(frame.listening ? RED : frame.connected ? 0xFF2B3747 : AMBER);
            canvas.drawCircle(footer.left + unit * 0.7f, cy, unit * 0.55f, fill);
            sans.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            sans.setTextSize(unit * 1.1f * frame.fontScale);
            String line;
            if (frame.listening) {
                sans.setColor(TEXT);
                line = frame.heard.isEmpty() ? "Listening…" : frame.heard;
            } else if (!frame.toast.isEmpty()) {
                sans.setColor(CYAN);
                line = frame.toast;
            } else if (!frame.connected) {
                sans.setColor(AMBER);
                line = "Reconnecting to " + (frame.hostName.isEmpty() ? "herdr deck" : frame.hostName) + "…";
            } else {
                sans.setColor(MUTED);
                line = "Tap touchbar or mic to talk  ·  “switch to …”  ·  “tell … to …”  ·  “press enter”";
            }
            float hostW = 0f;
            if (!frame.hostName.isEmpty()) {
                String host = frame.hostCount > 1 ? "⇄ " + frame.hostName : frame.hostName;
                sans.setTextSize(unit * 1.0f * frame.fontScale);
                int lineColor = sans.getColor();
                sans.setColor(MUTED);
                hostW = sans.measureText(host) + unit * 1.5f;
                canvas.drawText(host, footer.right - hostW + unit * 1.5f, cy + sans.getTextSize() * 0.35f, sans);
                sans.setColor(lineColor);
                sans.setTextSize(unit * 1.1f * frame.fontScale);
            }
            canvas.drawText(ellipsize(line, footer.width() - unit * 2f - hostW, sans),
                    footer.left + unit * 1.8f, cy + sans.getTextSize() * 0.35f, sans);
        }

        private static String ellipsize(String text, float maxWidth, Paint paint) {
            if (paint.measureText(text) <= maxWidth) return text;
            String t = text;
            while (t.length() > 1 && paint.measureText(t + "…") > maxWidth) t = t.substring(0, t.length() - 1);
            return t + "…";
        }

        private static int lineColor(String line) {
            String t = line.trim();
            if (t.startsWith("❯") || t.startsWith(">") || t.startsWith("›")) return CYAN;
            if (t.startsWith("●") || t.startsWith("⏺")) return GREEN;
            if (t.startsWith("✗") || t.toLowerCase().startsWith("error")) return RED;
            if (t.startsWith("─") || t.startsWith("│") || t.startsWith("╭") || t.startsWith("╰")) return 0xFF3A4658;
            return TEXT;
        }

        static int statusColor(String status) {
            switch (status == null ? "" : status) {
                case "working": return CYAN;
                case "blocked": return AMBER;
                case "done": return VIOLET;
                case "idle": return GREEN;
                default: return MUTED;
            }
        }
    }
}
