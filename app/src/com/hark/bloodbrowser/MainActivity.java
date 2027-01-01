package com.hark.bloodbrowser;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.method.LinkMovementMethod;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class MainActivity extends Activity {
    private static final int RED = 0xFFB00020;
    private static final String HOME = "https://html.duckduckgo.com/html/";
    /** Collects every visible link's box (page coordinates) so taps on the screenshot can follow links. */
    private static final String LINK_SCRIPT =
            "(() => { const out = []; for (const a of document.querySelectorAll('a[href]')) {"
            + " const r = a.getBoundingClientRect(); if (r.width > 0 && r.height > 0)"
            + " out.push([a.href, r.left + scrollX, r.top + scrollY, r.width, r.height]);"
            + " if (out.length >= 3000) break; }"
            + " return { title: document.title, url: location.href, links: out }; })()";

    private EngineServer engine;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AtomicInteger generation = new AtomicInteger();
    private final ArrayDeque<String> history = new ArrayDeque<>();
    private String current;

    private EditText address;
    private Button back;
    private Button tabPage;
    private Button tabReader;
    private ProgressBar progress;
    private TextView status;
    private ScrollView pageScroll;
    private LinearLayout pageTiles;
    private ScrollView readerScroll;
    private TextView reader;
    private boolean showingReader;

    private final List<float[]> linkBoxes = new ArrayList<>();
    private final List<String> linkHrefs = new ArrayList<>();
    private float cssToPx = 1f;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        engine = new EngineServer(this);
        getWindow().setStatusBarColor(RED);
        setContentView(buildUi());
        String start = state != null ? state.getString("url") : null;
        if (state != null) {
            ArrayList<String> h = state.getStringArrayList("history");
            if (h != null) history.addAll(h);
        }
        if (start != null) navigate(start, false);
        else showMessage("Type an address or a search, then press Go.\nPages are fetched and drawn by the Blood engine on this device.");
        worker.execute(() -> {
            try { engine.ensureStarted(); }
            catch (Exception e) { ui.post(() -> showError("Could not start the Blood engine", e)); }
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (current != null) out.putString("url", current);
        out.putStringArrayList("history", new ArrayList<>(history));
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) { engine.stop(); worker.shutdownNow(); }
    }

    @Override
    public void onBackPressed() {
        if (!history.isEmpty()) goBack();
        else super.onBackPressed();
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setFitsSystemWindows(true);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), dp(4), dp(4), dp(4));
        bar.setBackgroundColor(RED);

        back = new Button(this);
        back.setText("\u2039");
        back.setTextSize(22);
        back.setTextColor(Color.WHITE);
        back.setBackgroundColor(Color.TRANSPARENT);
        back.setEnabled(false);
        back.setOnClickListener(v -> goBack());
        bar.addView(back, new LinearLayout.LayoutParams(dp(44), dp(44)));

        address = new EditText(this);
        address.setSingleLine(true);
        address.setHint("Search or enter address");
        address.setTextSize(15);
        address.setBackgroundColor(Color.WHITE);
        address.setPadding(dp(10), dp(6), dp(10), dp(6));
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setSelectAllOnFocus(true);
        address.setOnEditorActionListener((v, id, ev) -> {
            if (id == EditorInfo.IME_ACTION_GO || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) { go(); return true; }
            return false;
        });
        bar.addView(address, new LinearLayout.LayoutParams(0, dp(40), 1f));

        Button goBtn = new Button(this);
        goBtn.setText("Go");
        goBtn.setTextColor(Color.WHITE);
        goBtn.setBackgroundColor(Color.TRANSPARENT);
        goBtn.setOnClickListener(v -> go());
        bar.addView(goBtn, new LinearLayout.LayoutParams(dp(56), dp(44)));
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabPage = tabButton("Page");
        tabReader = tabButton("Reader");
        tabPage.setOnClickListener(v -> showTab(false));
        tabReader.setOnClickListener(v -> showTab(true));
        tabs.addView(tabPage, new LinearLayout.LayoutParams(0, dp(40), 1f));
        tabs.addView(tabReader, new LinearLayout.LayoutParams(0, dp(40), 1f));
        root.addView(tabs);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)));

        status = new TextView(this);
        status.setPadding(dp(16), dp(16), dp(16), dp(16));
        status.setTextSize(15);
        status.setTextIsSelectable(true);
        status.setVisibility(View.GONE);
        root.addView(status);

        pageScroll = new ScrollView(this);
        pageTiles = new LinearLayout(this);
        pageTiles.setOrientation(LinearLayout.VERTICAL);
        pageScroll.addView(pageTiles, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final GestureDetector taps = new GestureDetector(this, new TapListener());
        pageScroll.setOnTouchListener((v, e) -> { taps.onTouchEvent(e); return false; });
        root.addView(pageScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        readerScroll = new ScrollView(this);
        reader = new TextView(this);
        reader.setPadding(dp(16), dp(12), dp(16), dp(24));
        reader.setTextSize(16);
        reader.setLineSpacing(0, 1.15f);
        reader.setTextColor(0xFF202020);
        reader.setMovementMethod(LinkMovementMethod.getInstance());
        readerScroll.addView(reader);
        readerScroll.setVisibility(View.GONE);
        root.addView(readerScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        showTab(false);
        return root;
    }

    private final class TapListener extends GestureDetector.SimpleOnGestureListener {
        @Override public boolean onDown(MotionEvent e) { return true; }
        @Override public boolean onSingleTapUp(MotionEvent e) {
            onPageTap(e.getX(), e.getY() + pageScroll.getScrollY());
            return true;
        }
    }

    private Button tabButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setBackgroundColor(Color.WHITE);
        return b;
    }

    private void showTab(boolean readerTab) {
        showingReader = readerTab;
        pageScroll.setVisibility(readerTab ? View.GONE : View.VISIBLE);
        readerScroll.setVisibility(readerTab ? View.VISIBLE : View.GONE);
        tabPage.setTextColor(readerTab ? 0xFF777777 : RED);
        tabReader.setTextColor(readerTab ? RED : 0xFF777777);
    }

    private void go() {
        String q = address.getText().toString().trim();
        if (q.isEmpty()) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(address.getWindowToken(), 0);
        address.clearFocus();
        navigate(toUrl(q), true);
    }

    /** Addresses go straight to the engine; anything else becomes a DuckDuckGo (HTML) search. */
    static String toUrl(String q) {
        if (q.matches("(?i)^https?://\\S+$")) return q;
        if (!q.contains(" ") && q.matches("(?i)^(localhost|[a-z0-9-]+(\\.[a-z0-9-]+)+)(:\\d+)?(/\\S*)?$")) return "https://" + q;
        try {
            return HOME + "?q=" + URLEncoder.encode(q, "UTF-8");
        } catch (Exception e) {
            return HOME;
        }
    }

    /** Resolves relative links and unwraps DuckDuckGo's redirect links to their destination. */
    private String resolve(String href) {
        try {
            Uri base = Uri.parse(current == null ? HOME : current);
            Uri u = Uri.parse(href);
            String abs = u.isAbsolute() ? href : java.net.URI.create(base.toString()).resolve(href).toString();
            Uri a = Uri.parse(abs);
            if (a.getHost() != null && a.getHost().endsWith("duckduckgo.com") && "/l/".equals(a.getPath())) {
                String dest = a.getQueryParameter("uddg");
                if (dest != null && !dest.isEmpty()) return dest;
            }
            return abs;
        } catch (Exception e) {
            return href;
        }
    }

    private void openLink(String href) {
        if (href == null || href.startsWith("javascript:")) return;
        if (href.startsWith("#")) return;
        String url = resolve(href);
        String scheme = Uri.parse(url).getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            showStatus("Only http and https links open in Blood Browser:\n" + url);
            return;
        }
        navigate(url, true);
    }

    private void goBack() {
        if (history.isEmpty()) return;
        navigate(history.pop(), false);
    }

    private void navigate(final String url, boolean push) {
        if (push && current != null && !current.equals(url)) history.push(current);
        current = url;
        back.setEnabled(!history.isEmpty());
        address.setText(url);
        final int gen = generation.incrementAndGet();
        progress.setVisibility(View.VISIBLE);
        showStatus("Loading\u2026");
        DisplayMetrics dm = getResources().getDisplayMetrics();
        final int viewW = Math.max(dm.widthPixels, 1);
        final float scale = Math.min(2f, Math.max(1f, dm.density));
        final int cssWidth = Math.max(320, Math.round(viewW / dm.density));
        final int cssHeight = Math.max(480, Math.round(dm.heightPixels / dm.density));
        worker.execute(() -> {
            try {
                engine.ensureStarted();
                JSONObject req = new JSONObject();
                req.put("url", url);
                JSONArray outputs = new JSONArray();
                outputs.put("screenshot");
                outputs.put("markdown");
                outputs.put("data");
                req.put("outputs", outputs);
                req.put("script", LINK_SCRIPT);
                req.put("full_page", true);
                req.put("width", cssWidth);
                req.put("height", cssHeight);
                req.put("scale", scale);
                req.put("format", "jpeg");
                req.put("quality", 80);
                req.put("timeout_ms", 40000);
                final JSONObject res = post("/v1/render", req);
                if (gen != generation.get()) return;
                JSONObject shot = res.optJSONObject("screenshot");
                byte[] img = shot == null ? null : Base64.decode(shot.optString("base64", ""), Base64.DEFAULT);
                final List<Bitmap> tiles = img == null ? new ArrayList<>() : decodeTiles(img, viewW);
                final String md = res.optString("markdown", "");
                final JSONObject data = res.optJSONObject("data");
                final float pxPerCss = shot == null || shot.optInt("width", 0) == 0 ? 1f
                        : (float) viewW / shot.optInt("width") * ((float) shot.optInt("width") / cssWidth);
                ui.post(() -> {
                    if (gen != generation.get()) return;
                    showPage(tiles, md, data, pxPerCss);
                });
            } catch (final Exception e) {
                ui.post(() -> {
                    if (gen != generation.get()) return;
                    showError("Could not load " + url, e);
                });
            }
        });
    }

    /** Splits a tall screenshot into strips so no single bitmap exceeds GPU texture limits. */
    private static List<Bitmap> decodeTiles(byte[] img, int targetWidth) throws Exception {
        List<Bitmap> out = new ArrayList<>();
        BitmapRegionDecoder dec = BitmapRegionDecoder.newInstance(img, 0, img.length, false);
        try {
            int w = dec.getWidth();
            int h = dec.getHeight();
            int maxH = Math.min(h, 40000 * Math.max(1, w) / Math.max(1, targetWidth));
            int strip = 1024;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            for (int y = 0; y < maxH; y += strip) {
                Bitmap b = dec.decodeRegion(new Rect(0, y, w, Math.min(maxH, y + strip)), o);
                if (b != null) out.add(b);
            }
        } finally {
            dec.recycle();
        }
        return out;
    }

    private JSONObject post(String path, JSONObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + engine.port() + path).openConnection();
        try {
            c.setConnectTimeout(3000);
            c.setReadTimeout(60000);
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Authorization", "Bearer " + engine.token());
            byte[] b = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream o = c.getOutputStream()) { o.write(b); }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : readAll(in);
            if (code != 200) {
                String msg = text;
                try {
                    JSONObject err = new JSONObject(text);
                    JSONObject e = err.optJSONObject("error");
                    if (e != null) msg = e.optString("message", text);
                    else msg = err.optString("message", text);
                } catch (Exception ignored) { }
                throw new Exception("Engine answered " + code + ": " + msg);
            }
            return new JSONObject(text);
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    private void showPage(List<Bitmap> tiles, String md, JSONObject data, float pxPerCss) {
        progress.setVisibility(View.GONE);
        status.setVisibility(View.GONE);
        pageTiles.removeAllViews();
        for (Bitmap b : tiles) {
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_XY);
            iv.setImageBitmap(b);
            pageTiles.addView(iv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        pageScroll.scrollTo(0, 0);
        linkBoxes.clear();
        linkHrefs.clear();
        cssToPx = pxPerCss;
        if (data != null) {
            String finalUrl = data.optString("url", "");
            if (!finalUrl.isEmpty() && finalUrl.startsWith("http")) { current = finalUrl; address.setText(finalUrl); }
            JSONArray links = data.optJSONArray("links");
            if (links != null) {
                for (int i = 0; i < links.length(); i++) {
                    JSONArray l = links.optJSONArray(i);
                    if (l == null || l.length() < 5) continue;
                    linkHrefs.add(l.optString(0));
                    linkBoxes.add(new float[] {(float) l.optDouble(1), (float) l.optDouble(2), (float) l.optDouble(3), (float) l.optDouble(4)});
                }
            }
        }
        reader.setText(md.isEmpty() ? "(The engine extracted no text from this page.)" : Markdown.render(md, this::openLink));
        readerScroll.scrollTo(0, 0);
        if (tiles.isEmpty() && !showingReader) showTab(true);
    }

    private void onPageTap(float x, float y) {
        if (linkBoxes.isEmpty() || cssToPx <= 0) return;
        float cx = x / cssToPx;
        float cy = y / cssToPx;
        int best = -1;
        float bestArea = Float.MAX_VALUE;
        for (int i = 0; i < linkBoxes.size(); i++) {
            float[] r = linkBoxes.get(i);
            float pad = 4f;
            if (cx >= r[0] - pad && cx <= r[0] + r[2] + pad && cy >= r[1] - pad && cy <= r[1] + r[3] + pad) {
                float area = r[2] * r[3];
                if (area < bestArea) { bestArea = area; best = i; }
            }
        }
        if (best >= 0) openLink(linkHrefs.get(best));
    }

    private void showStatus(String text) {
        status.setText(text);
        status.setTextColor(0xFF444444);
        status.setVisibility(View.VISIBLE);
    }

    private void showMessage(String text) {
        progress.setVisibility(View.GONE);
        showStatus(text);
    }

    private void showError(String what, Exception e) {
        progress.setVisibility(View.GONE);
        String msg = e.getMessage() == null ? e.toString() : e.getMessage();
        status.setText(what + "\n\n" + msg + "\n\nTap Go to retry.");
        status.setTextColor(RED);
        status.setVisibility(View.VISIBLE);
    }
}
