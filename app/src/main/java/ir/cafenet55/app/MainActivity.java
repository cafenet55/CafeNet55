package ir.cafenet55.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.text.Spannable;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * CafeNet55 channel viewer, styled like a Telegram channel.
 *
 * t.me is filtered in Iran, so this app never relies on a single route.
 * It races several independent ways of reading the public web preview
 * (https://t.me/s/CafeNet55) and shows whichever answers first:
 *
 *   - direct / telegram.me / telegram.dog mirrors
 *   - allOrigins   (github.com/gnuns/allOrigins)
 *   - CodeTabs proxy, cors.lol, corsproxy.io, cors.workers.dev
 *   - Google Translate proxy (*.translate.goog)
 *   - RSSHub       (github.com/DIYgod/RSSHub) on several public instances
 *   - Jina Reader  (github.com/jina-ai/reader) as a last-resort text route
 *   - an optional user-supplied relay (see relay/cloudflare-worker.js)
 *
 * The last successful response is cached on the device, so the channel
 * still opens offline / when every route is temporarily unreachable.
 * Videos play inline, trying the direct CDN link first and then the
 * same proxy routes if the CDN is unreachable.
 */
public class MainActivity extends Activity {

    private static final String CHANNEL = "CafeNet55";
    private static final String IG_USER = "cafenet55";
    private static final String IG_URL =
            "https://www.instagram.com/" + IG_USER + "/";
    private static final String CHANNEL_NAME = "کافی‌نت طلوع سبزوار";
    private static final String TARGET = "https://t.me/s/" + CHANNEL;
    private static final String PREFS = "cafenet55";
    private static final String PREF_RELAY = "relay_prefix";
    private static final String PREF_DARK = "dark_theme";

    private static final int KIND_HTML = 0;
    private static final int KIND_RSS = 1;
    private static final int KIND_JINA = 2;
    private static final int KIND_JSON = 3; // allOrigins /get wrapper
    private static final int KIND_IG_JSON = 4; // Instagram web_profile_info
    private static final int KIND_IG_RSS = 5;
    private static final int KIND_IG_HTML = 6; // viewer-site mirror page

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final Map<String, Bitmap> imageCache = new ConcurrentHashMap<>();
    private final List<Post> posts = new ArrayList<>(); // newest first
    private final Set<Long> seenIds = new HashSet<>();

    private LinearLayout container;
    private ScrollView scrollView;
    private LinearLayout igContainer;
    private ScrollView igScrollView;
    private WebView igWebView;
    private LinearLayout rootView;
    private LinearLayout browserOverlay;
    private WebView browserWebView;
    private TextView browserTitle;
    private ProgressBar browserProgress;
    private String browserUrl = "";
    private ImageView headerAvatar;
    private TextView headerTitle;
    private Button joinButton;
    private final List<View> tabCells = new ArrayList<>();
    private final List<TextView> tabLabels = new ArrayList<>();
    private int currentTab = 0; // 0 = Telegram, 1 = Instagram
    private String statusTelegram = "";
    private String statusInstagram = "";
    private final List<Post> igPosts = new ArrayList<>();
    private boolean igLoaded = false;
    private boolean igLoading = false;
    private boolean igWebShown = false;
    private String igProfileName = "";
    private String igBio = "";
    private String igFollowers = "";
    private String igAvatarUrl = "";
    private TextView statusView;
    private TextView subtitleView;
    private ProgressBar progress;
    private Button loadOlderButton;
    private boolean loading = false;
    private boolean darkTheme = true;
    private String lastStatus = "";
    private String channelSubscribers = "";
    private VideoView currentVideo;

    // ---------------------------------------------------------------- model

    static class Post {
        long id;
        long timestamp; // millis, 0 if unknown
        String html = "";
        String plain = "";
        final List<String> images = new ArrayList<>();
        final List<String> reactions = new ArrayList<>();
        String video = "";
        String duration = "";
        String views = "";
        String likes = "";
        String comments = "";
        String timeText = "";
        String link = "";
        String docName = "";
        String docSize = "";
    }

    static class Route {
        final String name;
        final String url;
        final int kind;
        Route(String name, String url, int kind) {
            this.name = name; this.url = url; this.kind = kind;
        }
    }

    static class Result {
        final Route route;
        final String body;
        final List<Post> posts;
        Result(Route r, String b, List<Post> p) { route = r; body = b; posts = p; }
    }

    // --------------------------------------------------------------- colours

    private int cBg()        { return darkTheme ? 0xFF0E1621 : 0xFFDCE6EC; }
    private int cHeader()    { return darkTheme ? 0xFF17212B : 0xFFFFFFFF; }
    private int cBubble()    { return darkTheme ? 0xFF182533 : 0xFFFFFFFF; }
    private int cText()      { return darkTheme ? 0xFFFFFFFF : 0xFF111111; }
    private int cSecondary() { return darkTheme ? 0xFF7F91A4 : 0xFF707579; }
    private int cAccent()    { return darkTheme ? 0xFF64B5EF : 0xFF3390EC; }
    private int cChip()      { return darkTheme ? 0xFF24384B : 0xFFF0F2F5; }
    private int cPill()      { return darkTheme ? 0xCC1E2C3A : 0xCC8FA8B8; }

    // ------------------------------------------------------------------ UI

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        darkTheme = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(PREF_DARK, true);
        buildUi();
        boolean hadCache = loadCache();
        if (!hadCache) setStatus("در حال بارگذاری کانال…");
        refresh();
        NewPostReceiver.schedule(this);
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(
                        android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    android.Manifest.permission.POST_NOTIFICATIONS}, 55);
        }
        maybeShowJoinPopup();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        rootView = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setBackgroundColor(cBg());

        // ---- Telegram-style header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(cHeader());
        header.setElevation(dp(3));
        header.setPadding(dp(12), dp(8), dp(4), dp(8));

        headerAvatar = new ImageView(this);
        headerAvatar.setImageResource(R.drawable.ic_cafenet_logo);
        headerAvatar.setContentDescription(CHANNEL_NAME);
        headerAvatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        headerAvatar.setClipToOutline(true);
        headerAvatar.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        header.addView(headerAvatar,
                new LinearLayout.LayoutParams(dp(46), dp(46)));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(10), 0, dp(6), 0);
        headerTitle = new TextView(this);
        headerTitle.setText(CHANNEL_NAME);
        headerTitle.setTextColor(cText());
        headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        headerTitle.setTypeface(Typeface.DEFAULT_BOLD);
        headerTitle.setSingleLine(true);
        subtitleView = new TextView(this);
        subtitleView.setText(subtitleText());
        subtitleView.setTextColor(cSecondary());
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subtitleView.setSingleLine(true);
        titles.addView(headerTitle);
        titles.addView(subtitleView);
        header.addView(titles, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button refresh = headerButton("⟳");
        refresh.setOnClickListener(v -> {
            if (currentTab == 1) loadInstagram(true); else refresh();
        });
        header.addView(refresh);

        Button theme = headerButton(darkTheme ? "☀" : "🌙");
        theme.setOnClickListener(v -> {
            int y = scrollView != null ? scrollView.getScrollY() : 0;
            darkTheme = !darkTheme;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(PREF_DARK, darkTheme).apply();
            buildUi();
            renderAll(false);
            if (!igPosts.isEmpty()) renderInstagram();
            if (igWebShown) showInstagramWeb();
            setStatus(lastStatus);
            scrollView.post(() -> scrollView.scrollTo(0, y));
        });
        header.addView(theme);

        Button settings = headerButton("⚙");
        settings.setOnClickListener(v -> showSettings());
        header.addView(settings);

        root.addView(header);

        // ---- slim status row
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(dp(14), dp(5), dp(14), dp(2));
        progress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleSmall);
        progress.setVisibility(View.GONE);
        statusRow.addView(progress);
        statusView = new TextView(this);
        statusView.setTextColor(cSecondary());
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusView.setPadding(dp(8), 0, 0, 0);
        statusView.setText(lastStatus);
        statusRow.addView(statusView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(statusRow);

        // ---- feed (oldest at top, newest at bottom, like Telegram)
        FrameLayout content = new FrameLayout(this);
        scrollView = new ScrollView(this);
        container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(8), dp(4), dp(8), dp(14));
        scrollView.addView(container);
        content.addView(scrollView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        loadOlderButton = new Button(this);
        loadOlderButton.setText("نمایش پیام‌های قدیمی‌تر");
        loadOlderButton.setTextColor(cAccent());
        loadOlderButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(cPill());
        pill.setCornerRadius(dp(16));
        loadOlderButton.setBackground(pill);
        loadOlderButton.setVisibility(View.GONE);
        loadOlderButton.setOnClickListener(v -> loadOlder());

        // ---- join / follow bar (changes with the selected section)
        joinButton = new Button(this);
        joinButton.setText("عضویت در کانال");
        joinButton.setTextColor(cAccent());
        joinButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        joinButton.setTypeface(Typeface.DEFAULT_BOLD);
        joinButton.setBackgroundColor(cHeader());
        joinButton.setOnClickListener(v -> {
            if (currentTab == 1) openInstagram(); else openTelegram();
        });
        root.addView(joinButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        setContentView(root);
        applyTabUi();
    }

    private String subtitleText() {
        if (!channelSubscribers.isEmpty()) {
            return channelSubscribers + " مشترک";
        }
        return "کانال • @" + CHANNEL;
    }

    private Button headerButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(cSecondary());
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setPadding(dp(6), dp(4), dp(6), dp(4));
        b.setMinWidth(dp(42));
        b.setMinimumWidth(dp(42));
        return b;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private void setStatus(String s) {
        lastStatus = s;
        if (currentTab == 1) statusInstagram = s; else statusTelegram = s;
        ui.post(() -> { if (statusView != null) statusView.setText(s); });
    }

    private View tabCell(int iconRes, String label, int tab) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(0, dp(5), 0, dp(4));
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        cell.addView(icon, new LinearLayout.LayoutParams(dp(27), dp(27)));
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        text.setGravity(Gravity.CENTER);
        cell.addView(text);
        cell.setOnClickListener(v -> switchTab(tab));
        tabCells.add(cell);
        tabLabels.add(text);
        return cell;
    }

    private void switchTab(int tab) {
        if (currentTab == tab) return;
        currentTab = tab;
        applyTabUi();
        String st = tab == 1 ? statusInstagram : statusTelegram;
        lastStatus = st;
        if (statusView != null) statusView.setText(st);
        if (tab == 1 && !igLoaded) loadInstagram(false);
    }

    private void applyTabUi() {
        boolean ig = currentTab == 1;
        if (scrollView != null) {
            scrollView.setVisibility(ig ? View.GONE : View.VISIBLE);
        }
        if (igScrollView != null) {
            igScrollView.setVisibility(
                    ig && !igWebShown ? View.VISIBLE : View.GONE);
        }
        if (igWebView != null) {
            igWebView.setVisibility(
                    ig && igWebShown ? View.VISIBLE : View.GONE);
        }
        if (headerAvatar != null) {
            headerAvatar.setImageResource(R.drawable.ic_cafenet_logo);
            headerAvatar.setContentDescription(CHANNEL_NAME);
        }
        if (headerTitle != null) {
            headerTitle.setText(ig ? "@" + IG_USER : CHANNEL_NAME);
        }
        if (subtitleView != null) {
            subtitleView.setText(ig ? igSubtitleText() : subtitleText());
        }
        if (joinButton != null) {
            joinButton.setText(ig ? "دنبال کردن در اینستاگرام" : "عضویت در کانال");
            joinButton.setTextColor(ig ? 0xFFDD2A7B : cAccent());
        }
        for (int i = 0; i < tabLabels.size(); i++) {
            boolean selected = i == currentTab;
            tabLabels.get(i).setTextColor(selected
                    ? (i == 1 ? 0xFFDD2A7B : cAccent()) : cSecondary());
            tabLabels.get(i).setTypeface(selected
                    ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tabCells.get(i).setAlpha(selected ? 1f : 0.55f);
        }
    }

    private String igSubtitleText() {
        if (!igFollowers.isEmpty()) {
            return igFollowers + " دنبال‌کننده";
        }
        return "اینستاگرام • " + CHANNEL_NAME;
    }

    private void openInstagram() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("instagram://user?username=" + IG_USER)));
        } catch (Exception e) {
            openUrl(IG_URL);
        }
    }

    private void setLoading(boolean on) {
        ui.post(() -> {
            if (progress != null) {
                progress.setVisibility(on ? View.VISIBLE : View.GONE);
            }
        });
    }

    // ------------------------------------------------------------- fetching

    private List<Route> buildRoutes(String target, boolean firstPage) {
        List<Route> routes = new ArrayList<>();
        String enc = urlEncode(target);

        String relay = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(PREF_RELAY, "").trim();
        if (!relay.isEmpty()) {
            String u = relay.contains("{url}")
                    ? relay.replace("{url}", enc)
                    : relay + enc;
            routes.add(new Route("رله‌ی اختصاصی شما", u, KIND_HTML));
        }

        routes.add(new Route("مستقیم t.me", target, KIND_HTML));
        routes.add(new Route("telegram.me",
                target.replace("https://t.me/", "https://telegram.me/"), KIND_HTML));
        routes.add(new Route("telegram.dog",
                target.replace("https://t.me/", "https://telegram.dog/"), KIND_HTML));
        routes.add(new Route("allOrigins",
                "https://api.allorigins.win/raw?url=" + enc, KIND_HTML));
        routes.add(new Route("allOrigins (JSON)",
                "https://api.allorigins.win/get?url=" + enc, KIND_JSON));
        routes.add(new Route("CodeTabs",
                "https://codetabs.io/v1/proxy?quest=" + enc, KIND_HTML));
        routes.add(new Route("CodeTabs.net",
                "https://codetabs.net/v1/proxy?quest=" + enc, KIND_HTML));
        routes.add(new Route("cors.lol",
                "https://api.cors.lol/?url=" + enc, KIND_HTML));
        routes.add(new Route("corsproxy.io",
                "https://corsproxy.io/?url=" + enc, KIND_HTML));
        routes.add(new Route("cors.workers.dev",
                "https://test.cors.workers.dev/?" + target, KIND_HTML));
        if (firstPage) {
            routes.add(new Route("ترجمه‌ی گوگل",
                    "https://t-me.translate.goog/s/" + CHANNEL
                            + "?_x_tr_sl=auto&_x_tr_tl=fa&_x_tr_hl=fa&_x_tr_pto=wapp",
                    KIND_HTML));
            routes.add(new Route("RSSHub",
                    "https://rsshub.app/telegram/channel/" + CHANNEL, KIND_RSS));
            routes.add(new Route("RSSHub (rssforever)",
                    "https://rsshub.rssforever.com/telegram/channel/" + CHANNEL,
                    KIND_RSS));
            routes.add(new Route("RSSHub (slarker)",
                    "https://hub.slarker.me/telegram/channel/" + CHANNEL, KIND_RSS));
            routes.add(new Route("RSSHub (ktachibana)",
                    "https://rsshub.ktachibana.party/telegram/channel/" + CHANNEL,
                    KIND_RSS));
        }
        return routes;
    }

    private void refresh() {
        if (loading) return;
        loading = true;
        setLoading(true);
        setStatus("در حال بروزرسانی…");
        pool.execute(() -> {
            Result r = race(buildRoutes(TARGET, true));
            if (r == null) {
                r = race(Collections.singletonList(new Route("Jina Reader",
                        "https://r.jina.ai/" + TARGET, KIND_JINA)));
            }
            final Result result = r;
            ui.post(() -> {
                loading = false;
                setLoading(false);
                if (result == null) {
                    if (posts.isEmpty()) {
                        setStatus("اتصال برقرار نشد. اینترنت را بررسی کنید و دوباره "
                                + "تلاش کنید؛ یا از ⚙ یک رله‌ی اختصاصی تنظیم کنید.");
                    } else {
                        setStatus("بروزرسانی نشد؛ نسخه‌ی ذخیره‌شده نمایش داده می‌شود.");
                    }
                    return;
                }
                posts.clear();
                seenIds.clear();
                for (Post p : result.posts) {
                    if (p.id == 0 || seenIds.add(p.id)) posts.add(p);
                }
                if (subtitleView != null) subtitleView.setText(subtitleText());
                renderAll(true);
                saveCache(result);
                setStatus("بروزرسانی شد • "
                        + new SimpleDateFormat("HH:mm", Locale.getDefault())
                                .format(new Date()));
            });
        });
    }

    private void loadOlder() {
        if (loading || posts.isEmpty()) return;
        long oldest = Long.MAX_VALUE;
        for (Post p : posts) if (p.id > 0) oldest = Math.min(oldest, p.id);
        if (oldest == Long.MAX_VALUE) return;
        final long before = oldest;
        final int oldScrollY = scrollView.getScrollY();
        final int oldHeight = container.getHeight();
        loading = true;
        setLoading(true);
        setStatus("در حال گرفتن پیام‌های قدیمی‌تر…");
        pool.execute(() -> {
            String target = TARGET + "?before=" + before;
            Result r = race(buildRoutes(target, false));
            final Result result = r;
            ui.post(() -> {
                loading = false;
                setLoading(false);
                if (result == null) {
                    setStatus("پیام‌های قدیمی‌تر گرفته نشد؛ دوباره تلاش کنید.");
                    return;
                }
                int added = 0;
                for (Post p : result.posts) {
                    if (p.id > 0 && seenIds.add(p.id)) { posts.add(p); added++; }
                }
                renderAll(false);
                // Keep the reader where they were.
                scrollView.post(() -> scrollView.scrollTo(0,
                        oldScrollY + Math.max(0, container.getHeight() - oldHeight)));
                setStatus(added > 0
                        ? added + " پیام قدیمی‌تر اضافه شد."
                        : "پیام قدیمی‌تری پیدا نشد.");
            });
        });
    }

    /** Race all routes in parallel; first one that parses into posts wins. */
    private Result race(List<Route> routes) {
        ExecutorService racePool = Executors.newFixedThreadPool(
                Math.max(1, Math.min(routes.size(), 16)));
        ExecutorCompletionService<Result> ecs =
                new ExecutorCompletionService<>(racePool);
        List<Future<Result>> futures = new ArrayList<>();
        for (Route route : routes) {
            Callable<Result> task = () -> {
                String body = httpGet(route.url);
                if (body == null || body.length() < 200) return null;
                List<Post> parsed = parse(route.kind, body);
                if (parsed.isEmpty()) return null;
                if (route.kind != KIND_JINA && route.kind < KIND_IG_JSON
                        && parsed.size() < 3) return null;
                return new Result(route, body, parsed);
            };
            futures.add(ecs.submit(task));
        }
        Result winner = null;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        try {
            for (int i = 0; i < routes.size(); i++) {
                long left = deadline - System.nanoTime();
                if (left <= 0) break;
                Future<Result> f = ecs.poll(left, TimeUnit.NANOSECONDS);
                if (f == null) break;
                try {
                    Result r = f.get();
                    if (r != null) { winner = r; break; }
                } catch (Exception ignored) { }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            for (Future<Result> f : futures) f.cancel(true);
            racePool.shutdownNow();
        }
        return winner;
    }

    private String httpGet(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(12000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 "
                            + "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept",
                    "text/html,application/xhtml+xml,application/rss+xml,"
                            + "application/json,text/plain,*/*");
            if (url.contains("instagram.com/api")) {
                conn.setRequestProperty("x-ig-app-id", "936619743392459");
                conn.setRequestProperty("Referer", IG_URL);
            }
            conn.setRequestProperty("Accept-Language", "fa,en;q=0.8");
            conn.setRequestProperty("Accept-Encoding", "gzip");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            InputStream in = conn.getInputStream();
            if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) {
                in = new GZIPInputStream(in);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8))) {
                char[] buf = new char[16384];
                int n;
                while ((n = reader.read(buf)) != -1) {
                    sb.append(buf, 0, n);
                    if (sb.length() > 4_000_000) break;
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ------------------------------------------------------- HTML normalising

    /**
     * Some routes (RSSHub especially) return the post HTML entity-escaped,
     * e.g. &amp;lt;p&amp;gt;&amp;lt;span class="emoji"&amp;gt;🔊… — which
     * rendered literally as visible tags. Unescape until real tags appear.
     */
    static String unescapeIfEscaped(String s) {
        if (s == null) return "";
        int guard = 0;
        while ((s.contains("&lt;") || s.contains("&gt;")
                || s.contains("&amp;lt;")) && guard++ < 4) {
            s = unescapeEntities(s);
        }
        return s;
    }

    static String unescapeEntities(String s) {
        if (s == null) return "";
        s = s.replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ");
        Matcher num = Pattern.compile("&#(\\d+);").matcher(s);
        StringBuffer sb = new StringBuffer();
        while (num.find()) {
            int code = Integer.parseInt(num.group(1));
            num.appendReplacement(sb,
                    Matcher.quoteReplacement(String.valueOf((char) code)));
        }
        num.appendTail(sb);
        Matcher hex = Pattern.compile("&#[xX]([0-9a-fA-F]+);").matcher(sb.toString());
        StringBuffer sb2 = new StringBuffer();
        while (hex.find()) {
            int code = Integer.parseInt(hex.group(1), 16);
            hex.appendReplacement(sb2,
                    Matcher.quoteReplacement(String.valueOf((char) code)));
        }
        hex.appendTail(sb2);
        return sb2.toString();
    }

    /** Reduce post HTML to the small tag set Android's Html.fromHtml renders. */
    static String normalizeHtml(String raw) {
        if (raw == null) return "";
        String s = unescapeIfEscaped(raw);
        s = s.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", "");
        s = s.replaceAll("(?is)<(img|video|source)[^>]*>", "");
        s = s.replaceAll("(?i)</p\\s*>", "<br><br>");
        s = s.replaceAll("(?i)<p(\\s[^>]*)?>", "");
        s = s.replaceAll("(?i)</div\\s*>", "<br>");
        s = s.replaceAll("(?i)<div(\\s[^>]*)?>", "");
        s = s.replaceAll("(?i)</?(span|font)(\\s[^>]*)?>", "");
        s = s.replaceAll("(?i)<strong(\\s[^>]*)?>", "<b>")
             .replaceAll("(?i)</strong\\s*>", "</b>")
             .replaceAll("(?i)<em(\\s[^>]*)?>", "<i>")
             .replaceAll("(?i)</em\\s*>", "</i>");
        // Keep only href on links.
        s = s.replaceAll("(?i)<a\\s+[^>]*?href\\s*=\\s*\"([^\"]*)\"[^>]*>",
                "<a href=\"$1\">");
        s = s.replaceAll("(?i)<a\\s+[^>]*?href\\s*=\\s*'([^']*)'[^>]*>",
                "<a href=\"$1\">");
        s = s.replaceAll("(?i)<a(?![^>]*href\\s*=)[^>]*>", "<a>");
        // Strip every other tag, keeping its text.
        s = s.replaceAll(
                "(?i)</?(?!(?:b|i|u|s|br|a|blockquote|code|pre|ul|ol|li|sub|sup|small|big|tt)\\b)[a-z][a-z0-9]*(\\s[^>]*)?/?>",
                "");
        // Drop attributes from the surviving simple tags.
        s = s.replaceAll("(?i)<(b|i|u|s|blockquote|code|pre|ul|ol|li|sub|sup|small|big|tt)(\\s[^>]*)?>",
                "<$1>");
        s = s.replaceAll("(?i)<br\\s*/?>", "<br>");
        s = s.replaceAll("(<br>\\s*){3,}", "<br><br>");
        s = s.replaceAll("^\\s*(<br>\\s*)+", "").replaceAll("(<br>\\s*)+$", "");
        return s.trim();
    }

    static String htmlToPlain(String html) {
        if (html == null || html.isEmpty()) return "";
        String s = normalizeHtml(html)
                .replaceAll("(?i)<br>", "\n")
                .replaceAll("<[^>]+>", "");
        s = unescapeEntities(s);
        return s.replaceAll("[ \\t]+", " ")
                .replaceAll("\n{3,}", "\n\n").trim();
    }

    // -------------------------------------------------------------- parsing

    private List<Post> parse(int kind, String body) {
        try {
            switch (kind) {
                case KIND_RSS: return parseRss(body);
                case KIND_IG_JSON: return parseInstagramJson(body);
                case KIND_IG_RSS: return parseRss(body);
                case KIND_IG_HTML: return parseInstagramHtml(body);
                case KIND_JINA: return parseJina(body);
                case KIND_JSON: {
                    JSONObject json = new JSONObject(body);
                    String contents = json.optString("contents", "");
                    return contents.isEmpty()
                            ? Collections.emptyList() : parseHtml(contents);
                }
                default: return parseHtml(body);
            }
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private List<Post> parseHtml(String html) {
        // Channel header info (subscriber count), when present.
        Matcher counters = Pattern.compile(
                "tgme_channel_info_counter.*?counter_value\">([^<]+)<"
                        + ".*?counter_type\">([^<]+)<",
                Pattern.DOTALL).matcher(html);
        while (counters.find()) {
            String type = counters.group(2).toLowerCase(Locale.US);
            if (type.contains("subscriber")) {
                channelSubscribers = counters.group(1).trim();
            }
        }

        List<Post> out = new ArrayList<>();
        Matcher m = Pattern.compile("data-post=\"" + CHANNEL + "/(\\d+)\"")
                .matcher(html);
        List<Integer> starts = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        while (m.find()) {
            starts.add(m.start());
            ids.add(Long.parseLong(m.group(1)));
        }
        Pattern bgPat = Pattern.compile(
                "(?:tgme_widget_message_photo_wrap|tgme_widget_message_video_thumb"
                        + "|link_preview_image)[^>]*?background-image:url\\('([^']+)'\\)");
        Pattern videoPat = Pattern.compile("<video[^>]+src=\"([^\"]+)\"");
        Pattern durationPat = Pattern.compile(
                "tgme_widget_message_video_duration\">([^<]+)<");
        Pattern viewsPat = Pattern.compile("tgme_widget_message_views\">([^<]+)<");
        Pattern timePat = Pattern.compile(
                "<time datetime=\"([^\"]+)\"[^>]*>([^<]*)</time>");
        Pattern reactionPat = Pattern.compile(
                "tgme_widget_message_reaction[^\"]*\"[^>]*>(.*?)</span>",
                Pattern.DOTALL);

        for (int i = 0; i < starts.size(); i++) {
            int end = (i + 1 < starts.size())
                    ? starts.get(i + 1)
                    : Math.min(html.length(), starts.get(i) + 60000);
            String chunk = html.substring(starts.get(i), end);
            long id = ids.get(i);
            boolean dup = false;
            for (Post p : out) if (p.id == id) { dup = true; break; }
            if (dup) continue;

            Post p = new Post();
            p.id = id;
            p.link = "https://t.me/" + CHANNEL + "/" + id;

            int textIdx = chunk.indexOf("tgme_widget_message_text");
            if (textIdx >= 0) {
                int gt = chunk.indexOf('>', textIdx);
                int close = gt >= 0 ? chunk.indexOf("</div>", gt) : -1;
                if (gt >= 0 && close > gt) {
                    p.html = normalizeHtml(chunk.substring(gt + 1, close));
                }
            }
            Matcher bg = bgPat.matcher(chunk);
            Set<String> imgs = new LinkedHashSet<>();
            while (bg.find()) {
                String u = bg.group(1).replace("&amp;", "&");
                if (u.contains("telesco.pe")) imgs.add(u);
            }
            p.images.addAll(imgs);

            Matcher doc = Pattern.compile(
                    "tgme_widget_message_document_title[^>]*>([^<]+)<"
                            + ".*?tgme_widget_message_document_extra[^>]*>([^<]+)<",
                    Pattern.DOTALL).matcher(chunk);
            if (doc.find()) {
                p.docName = unescapeEntities(doc.group(1)).trim();
                p.docSize = doc.group(2).trim();
            }

            Matcher vid = videoPat.matcher(chunk);
            if (vid.find()) p.video = vid.group(1).replace("&amp;", "&");
            Matcher dur = durationPat.matcher(chunk);
            if (dur.find()) p.duration = dur.group(1).trim();

            Matcher views = viewsPat.matcher(chunk);
            if (views.find()) p.views = views.group(1).trim();

            Matcher time = timePat.matcher(chunk);
            if (time.find()) {
                p.timestamp = parseIso(time.group(1));
                p.timeText = p.timestamp > 0
                        ? new SimpleDateFormat("HH:mm", Locale.getDefault())
                                .format(new Date(p.timestamp))
                        : time.group(2).trim();
            }

            Matcher reaction = reactionPat.matcher(chunk);
            while (reaction.find()) {
                String r = htmlToPlain(reaction.group(1));
                if (!r.isEmpty() && p.reactions.size() < 6) p.reactions.add(r);
            }

            p.plain = htmlToPlain(p.html);
            if (!p.plain.isEmpty() || !p.images.isEmpty() || !p.video.isEmpty()
                    || !p.docName.isEmpty()) {
                out.add(p);
            }
        }
        Collections.reverse(out); // page is oldest-first; store newest-first
        return out;
    }

    private List<Post> parseRss(String xml) {
        List<Post> out = new ArrayList<>();
        Matcher items = Pattern.compile("<item>(.*?)</item>", Pattern.DOTALL)
                .matcher(xml);
        while (items.find()) {
            String item = items.group(1);
            Post p = new Post();
            p.link = unescapeEntities(xmlTag(item, "link"));
            Matcher idm = Pattern.compile("/(\\d+)(?:\\?.*)?$").matcher(p.link);
            if (idm.find()) p.id = Long.parseLong(idm.group(1));

            String desc = unescapeIfEscaped(xmlTag(item, "description"));

            Matcher vid = Pattern.compile(
                    "<(?:video|source)[^>]+src=\"([^\"]+\\.mp4[^\"]*)\"")
                    .matcher(desc);
            if (vid.find()) p.video = vid.group(1).replace("&amp;", "&");
            if (p.video.isEmpty()) {
                Matcher enc = Pattern.compile(
                        "<enclosure[^>]+url=\"([^\"]+)\"[^>]*type=\"video")
                        .matcher(item);
                if (enc.find()) p.video = enc.group(1).replace("&amp;", "&");
            }

            Matcher img = Pattern.compile("<img[^>]+src=\"([^\"]+)\"").matcher(desc);
            Set<String> imgs = new LinkedHashSet<>();
            while (img.find()) imgs.add(img.group(1).replace("&amp;", "&"));
            p.images.addAll(imgs);

            Matcher docFile = Pattern.compile(
                    "([\\w\\-\\.]+\\.(?:pdf|zip|rar|docx?|xlsx?|pptx?))",
                    Pattern.CASE_INSENSITIVE).matcher(desc);
            if (docFile.find()) {
                p.docName = docFile.group(1);
                Matcher docSize = Pattern.compile(
                        "(\\d+(?:\\.\\d+)?\\s*(?:KB|MB|GB))")
                        .matcher(desc);
                if (docSize.find()) p.docSize = docSize.group(1);
            }

            p.html = normalizeHtml(desc);
            if (htmlToPlain(p.html).isEmpty()) {
                p.html = normalizeHtml(xmlTag(item, "title"));
            }
            p.plain = htmlToPlain(p.html);

            String pubDate = xmlTag(item, "pubDate");
            p.timestamp = parseRssDate(pubDate);
            p.timeText = p.timestamp > 0
                    ? new SimpleDateFormat("HH:mm", Locale.getDefault())
                            .format(new Date(p.timestamp))
                    : pubDate;

            if (!p.plain.isEmpty() || !p.images.isEmpty() || !p.video.isEmpty()) {
                out.add(p);
            }
        }
        return out; // RSS is already newest-first
    }

    private List<Post> parseJina(String text) {
        if (!text.contains(CHANNEL) || text.length() < 500) {
            return Collections.emptyList();
        }
        String cleaned = text
                .replaceAll("!\\[[^]]*]\\([^)]*\\)", "")
                .replaceAll("\\[([^]]+)]\\(https?://[^)]*\\)", "$1")
                .trim();
        Post p = new Post();
        p.id = 0;
        p.plain = cleaned;
        p.html = cleaned.replace("&", "&amp;").replace("<", "&lt;")
                .replace("\n", "<br>");
        p.link = TARGET;
        return Collections.singletonList(p);
    }

    private String xmlTag(String xml, String tag) {
        Matcher m = Pattern.compile(
                "<" + tag + ">(?:<!\\[CDATA\\[)?(.*?)(?:]]>)?</" + tag + ">",
                Pattern.DOTALL).matcher(xml);
        return m.find() ? m.group(1).trim() : "";
    }

    private long parseIso(String iso) {
        String[] patterns = {
                "yyyy-MM-dd'T'HH:mm:ssXXX",
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
                "yyyy-MM-dd'T'HH:mm:ss'Z'"};
        for (String pattern : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
                f.setTimeZone(TimeZone.getTimeZone("UTC"));
                Date d = f.parse(iso);
                if (d != null) return d.getTime();
            } catch (Exception ignored) { }
        }
        return 0;
    }

    private long parseRssDate(String s) {
        String[] patterns = {
                "EEE, dd MMM yyyy HH:mm:ss zzz",
                "EEE, dd MMM yyyy HH:mm:ss Z",
                "yyyy-MM-dd'T'HH:mm:ssXXX"};
        for (String pattern : patterns) {
            try {
                Date d = new SimpleDateFormat(pattern, Locale.US).parse(s);
                if (d != null) return d.getTime();
            } catch (Exception ignored) { }
        }
        return 0;
    }


    // ------------------------------------------------------------ instagram
    //
    // Instagram has no public feed and instagram.com is filtered in Iran,
    // so the Instagram section races several independent ways of reading
    // the public profile @cafenet55 without any login:
    //   - Instagram's own web_profile_info JSON (direct + via proxies)
    //   - RSSHub Picuki/Instagram routes on public instances
    //   - public viewer mirrors (Dumpor/Greatfon/Smihub/Imginn/Picnob)
    // If none of those parse into posts, the section falls back to an
    // embedded web view of a viewer mirror, so the page still opens.

    private List<Route> buildIgRoutes() {
        List<Route> routes = new ArrayList<>();
        String api = "https://www.instagram.com/api/v1/users/"
                + "web_profile_info/?username=" + IG_USER;
        String enc = urlEncode(api);

        String relay = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(PREF_RELAY, "").trim();
        if (!relay.isEmpty()) {
            routes.add(new Route("relay",
                    relay.contains("{url}") ? relay.replace("{url}", enc)
                            : relay + enc, KIND_IG_JSON));
        }
        routes.add(new Route("ig-api", api, KIND_IG_JSON));
        routes.add(new Route("ig-api-i",
                "https://i.instagram.com/api/v1/users/web_profile_info/"
                        + "?username=" + IG_USER, KIND_IG_JSON));
        routes.add(new Route("allOrigins",
                "https://api.allorigins.win/raw?url=" + enc, KIND_IG_JSON));
        routes.add(new Route("CodeTabs",
                "https://codetabs.io/v1/proxy?quest=" + enc, KIND_IG_JSON));
        routes.add(new Route("cors.lol",
                "https://api.cors.lol/?url=" + enc, KIND_IG_JSON));
        routes.add(new Route("CodeTabs.net",
                "https://codetabs.net/v1/proxy?quest=" + enc, KIND_IG_JSON));
        routes.add(new Route("corsproxy.io",
                "https://corsproxy.io/?url=" + enc, KIND_IG_JSON));
        routes.add(new Route("cors.workers.dev",
                "https://test.cors.workers.dev/?" + api, KIND_IG_JSON));
        routes.add(new Route("cors.eu.org",
                "https://cors.eu.org/" + api, KIND_IG_JSON));

        String[] instances = {
                "https://rsshub.app", "https://rsshub.rssforever.com",
                "https://hub.slarker.me", "https://rsshub.ktachibana.party"};
        for (String base : instances) {
            routes.add(new Route("rsshub-picuki",
                    base + "/picuki/profile/" + IG_USER, KIND_IG_RSS));
            routes.add(new Route("rsshub-ig",
                    base + "/instagram/user/" + IG_USER, KIND_IG_RSS));
        }

        String[] mirrors = {
                "https://dumpor.io/v/" + IG_USER,
                "https://greatfon.com/v/" + IG_USER,
                "https://smihub.com/v/" + IG_USER,
                "https://imginn.com/" + IG_USER + "/",
                "https://www.picnob.com/profile/" + IG_USER,
                "https://www.pixwox.com/profile/" + IG_USER};
        for (String m : mirrors) {
            routes.add(new Route("mirror", m, KIND_IG_HTML));
        }
        routes.add(new Route("mirror-proxy",
                "https://api.allorigins.win/raw?url="
                        + urlEncode("https://imginn.com/" + IG_USER + "/"),
                KIND_IG_HTML));
        routes.add(new Route("mirror-proxy2",
                "https://codetabs.io/v1/proxy?quest="
                        + urlEncode("https://www.picnob.com/profile/" + IG_USER),
                KIND_IG_HTML));
        return routes;
    }

    private void loadInstagram(boolean force) {
        if (igLoading) return;
        if (!force && igLoaded) return;
        igLoaded = true;
        if (igPosts.isEmpty()) loadIgCache();
        igLoading = true;
        setLoading(true);
        setStatus("در حال بارگذاری اینستاگرام…");
        if (igPosts.isEmpty() && !igWebShown) renderInstagram();
        pool.execute(() -> {
            Result r = race(buildIgRoutes());
            final Result result = r;
            ui.post(() -> {
                igLoading = false;
                setLoading(false);
                if (result != null && !result.posts.isEmpty()) {
                    igWebShown = false;
                    igPosts.clear();
                    Set<String> seen = new HashSet<>();
                    for (Post post : result.posts) {
                        String key = !post.link.isEmpty() ? post.link
                                : String.valueOf(post.id);
                        if (seen.add(key)) igPosts.add(post);
                    }
                    applyTabUi();
                    renderInstagram();
                    saveIgCache(result);
                    setStatus("بروزرسانی شد • "
                            + new SimpleDateFormat("HH:mm",
                                    Locale.getDefault()).format(new Date()));
                } else if (!igPosts.isEmpty()) {
                    setStatus("بروزرسانی نشد؛ نسخه‌ی ذخیره‌شده نمایش داده می‌شود.");
                } else {
                    // Native routes gave nothing: open the viewer mirror
                    // inside the app so the page still shows.
                    setStatus("در حال باز کردن صفحه‌ی اینستاگرام…");
                    showInstagramWeb();
                }
            });
        });
    }

    private List<Post> parseInstagramJson(String body) {
        List<Post> out = new ArrayList<>();
        try {
            String trimmed = body.trim();
            int start = trimmed.indexOf('{');
            if (start > 0) trimmed = trimmed.substring(start);
            JSONObject root = new JSONObject(trimmed);
            JSONObject user = null;
            JSONObject data = root.optJSONObject("data");
            if (data != null) user = data.optJSONObject("user");
            if (user == null) {
                JSONObject graphql = root.optJSONObject("graphql");
                if (graphql != null) user = graphql.optJSONObject("user");
            }
            if (user == null) user = root.optJSONObject("user");
            if (user != null) {
                igProfileName = user.optString("full_name", igProfileName);
                igBio = user.optString("biography", igBio);
                String pic = user.optString("profile_pic_url_hd",
                        user.optString("profile_pic_url", ""));
                if (!pic.isEmpty()) igAvatarUrl = pic;
                JSONObject followedBy = user.optJSONObject("edge_followed_by");
                if (followedBy != null) {
                    igFollowers = formatCount(followedBy.optLong("count", 0));
                }
                JSONObject timeline =
                        user.optJSONObject("edge_owner_to_timeline_media");
                if (timeline != null) {
                    JSONArray edges = timeline.optJSONArray("edges");
                    if (edges != null) {
                        for (int i = 0; i < edges.length(); i++) {
                            JSONObject node = edges.optJSONObject(i) == null
                                    ? null
                                    : edges.optJSONObject(i)
                                            .optJSONObject("node");
                            if (node != null) out.add(igPostFromNode(node));
                        }
                    }
                }
            }
            if (out.isEmpty() && data != null) {
                // Newer GraphQL connection shape.
                for (String key : new String[]{
                        "xdt_api__v1__feed__user_timeline_graphql_connection",
                        "xdt_api__v1__clips__user__connection_v2"}) {
                    JSONObject conn = data.optJSONObject(key);
                    if (conn == null) continue;
                    JSONArray edges = conn.optJSONArray("edges");
                    if (edges == null) continue;
                    for (int i = 0; i < edges.length(); i++) {
                        JSONObject edge = edges.optJSONObject(i);
                        JSONObject node = edge == null ? null
                                : edge.optJSONObject("node");
                        if (node != null) out.add(igPostFromNode(node));
                    }
                    if (!out.isEmpty()) break;
                }
            }
        } catch (Exception ignored) { }
        if (out.isEmpty()) out = parseInstagramJsonRegex(body);
        List<Post> clean = new ArrayList<>();
        for (Post post : out) {
            if (!post.images.isEmpty() || !post.video.isEmpty()
                    || !post.plain.isEmpty()) clean.add(post);
        }
        return clean;
    }

    private Post igPostFromNode(JSONObject node) {
        Post post = new Post();
        String code = node.optString("shortcode",
                node.optString("code", ""));
        post.id = 9_000_000_000L + Math.abs((long) code.hashCode());
        post.link = code.isEmpty() ? IG_URL
                : "https://www.instagram.com/p/" + code + "/";

        long ts = node.optLong("taken_at_timestamp",
                node.optLong("taken_at", 0));
        if (ts > 0) {
            post.timestamp = ts * 1000L;
            post.timeText = new SimpleDateFormat("HH:mm",
                    Locale.getDefault()).format(new Date(post.timestamp));
        }

        String display = node.optString("display_url", "");
        if (display.isEmpty()) {
            JSONObject versions = node.optJSONObject("image_versions2");
            JSONArray candidates = versions == null ? null
                    : versions.optJSONArray("candidates");
            if (candidates != null && candidates.length() > 0) {
                display = candidates.optJSONObject(0)
                        .optString("url", "");
            }
        }
        if (display.isEmpty()) display = node.optString("thumbnail_src", "");
        if (!display.isEmpty()) post.images.add(display);

        if (node.optBoolean("is_video", false)
                || node.optInt("media_type", 0) == 2) {
            post.video = node.optString("video_url", "");
            if (post.video.isEmpty()) {
                JSONArray vv = node.optJSONArray("video_versions");
                if (vv != null && vv.length() > 0) {
                    post.video = vv.optJSONObject(0).optString("url", "");
                }
            }
        }

        // Carousel children.
        JSONObject sidecar = node.optJSONObject("edge_sidecar_to_children");
        JSONArray children = sidecar == null ? null
                : sidecar.optJSONArray("edges");
        if (children != null) {
            for (int i = 0; i < children.length(); i++) {
                JSONObject childEdge = children.optJSONObject(i);
                JSONObject child = childEdge == null ? null
                        : childEdge.optJSONObject("node");
                if (child == null) continue;
                String url = child.optString("display_url", "");
                if (!url.isEmpty() && !post.images.contains(url)) {
                    post.images.add(url);
                }
            }
        }
        JSONArray carousel = node.optJSONArray("carousel_media");
        if (carousel != null) {
            for (int i = 0; i < carousel.length(); i++) {
                JSONObject item = carousel.optJSONObject(i);
                if (item == null) continue;
                JSONObject versions = item.optJSONObject("image_versions2");
                JSONArray candidates = versions == null ? null
                        : versions.optJSONArray("candidates");
                if (candidates != null && candidates.length() > 0) {
                    String url = candidates.optJSONObject(0)
                            .optString("url", "");
                    if (!url.isEmpty() && !post.images.contains(url)) {
                        post.images.add(url);
                    }
                }
            }
        }

        String caption = "";
        JSONObject captionEdge = node.optJSONObject("edge_media_to_caption");
        JSONArray captionEdges = captionEdge == null ? null
                : captionEdge.optJSONArray("edges");
        if (captionEdges != null && captionEdges.length() > 0) {
            JSONObject capNode = captionEdges.optJSONObject(0)
                    .optJSONObject("node");
            if (capNode != null) caption = capNode.optString("text", "");
        }
        if (caption.isEmpty()) {
            JSONObject cap = node.optJSONObject("caption");
            if (cap != null) caption = cap.optString("text", "");
        }
        post.plain = caption.trim();
        post.html = post.plain.replace("&", "&amp;").replace("<", "&lt;")
                .replace("\n", "<br>");

        JSONObject likedBy = node.optJSONObject("edge_liked_by");
        if (likedBy == null) {
            likedBy = node.optJSONObject("edge_media_preview_like");
        }
        long likes = likedBy != null ? likedBy.optLong("count", 0)
                : node.optLong("like_count", 0);
        if (likes > 0) post.likes = formatCount(likes);
        JSONObject commentsEdge =
                node.optJSONObject("edge_media_to_comment");
        long comments = commentsEdge != null
                ? commentsEdge.optLong("count", 0)
                : node.optLong("comment_count", 0);
        if (comments > 0) post.comments = formatCount(comments);
        return post;
    }

    private List<Post> parseInstagramJsonRegex(String body) {
        List<Post> out = new ArrayList<>();
        Matcher m = Pattern.compile(
                "\"shortcode\"\\s*:\\s*\"([A-Za-z0-9_-]+)\"").matcher(body);
        Set<String> seen = new HashSet<>();
        while (m.find() && out.size() < 24) {
            String code = m.group(1);
            if (!seen.add(code)) continue;
            int from = m.start();
            int to = Math.min(body.length(), from + 6000);
            String window = body.substring(from, to);
            Post post = new Post();
            post.id = 9_000_000_000L + Math.abs((long) code.hashCode());
            post.link = "https://www.instagram.com/p/" + code + "/";
            Matcher img = Pattern.compile(
                    "\"display_url\"\\s*:\\s*\"([^\"]+)\"").matcher(window);
            if (img.find()) post.images.add(jsonUnescape(img.group(1)));
            Matcher vid = Pattern.compile(
                    "\"video_url\"\\s*:\\s*\"([^\"]+)\"").matcher(window);
            if (vid.find()) post.video = jsonUnescape(vid.group(1));
            if (!post.images.isEmpty() || !post.video.isEmpty()) {
                out.add(post);
            }
        }
        return out;
    }

    private List<Post> parseInstagramHtml(String html) {
        List<Post> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Matcher img = Pattern.compile(
                "<img[^>]+src=\"([^\"]+)\"[^>]*>",
                Pattern.CASE_INSENSITIVE).matcher(html);
        while (img.find() && out.size() < 24) {
            String src = unescapeEntities(img.group(1));
            Matcher altM = Pattern.compile("alt=\"([^\"]*)\"",
                    Pattern.CASE_INSENSITIVE).matcher(img.group(0));
            String alt = altM.find()
                    ? unescapeEntities(altM.group(1)).trim() : "";
            boolean igMedia = src.contains("cdninstagram")
                    || src.contains("fbcdn") || src.contains("scontent");
            if (!igMedia) continue;
            if (src.contains("s150x150") || src.contains("profile_pic")) {
                continue;
            }
            if (!seen.add(src)) continue;
            Post post = new Post();
            post.id = 9_000_000_000L + Math.abs((long) src.hashCode());
            post.images.add(src);
            post.link = IG_URL;
            if (alt.length() > 3 && !alt.equalsIgnoreCase(IG_USER)) {
                post.plain = alt;
                post.html = alt.replace("&", "&amp;").replace("<", "&lt;");
            }
            out.add(post);
        }
        // Attach post links when the mirror exposes them.
        Matcher links = Pattern.compile(
                "instagram\\.com/(?:p|reel)/([A-Za-z0-9_-]+)").matcher(html);
        int i = 0;
        Set<String> codes = new HashSet<>();
        while (links.find() && i < out.size()) {
            if (codes.add(links.group(1))) {
                out.get(i).link = "https://www.instagram.com/p/"
                        + links.group(1) + "/";
                i++;
            }
        }
        return out.size() >= 2 ? out : Collections.emptyList();
    }

    private static String jsonUnescape(String s) {
        return s.replace("\\u0026", "&").replace("\\/", "/")
                .replace("\\\"", "\"");
    }

    private static String formatCount(long n) {
        if (n >= 1_000_000) {
            return String.format(Locale.US, "%.1fM", n / 1_000_000.0)
                    .replace(".0M", "M");
        }
        if (n >= 10_000) {
            return String.format(Locale.US, "%.1fK", n / 1_000.0)
                    .replace(".0K", "K");
        }
        return String.valueOf(n);
    }

    private void renderInstagram() {
        if (igContainer == null) return;
        igContainer.removeAllViews();

        // Profile card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(cBubble());
        cardBg.setCornerRadius(dp(14));
        card.setBackground(cardBg);
        card.setPadding(dp(16), dp(16), dp(16), dp(14));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.setMargins(dp(2), dp(6), dp(2), dp(10));
        card.setLayoutParams(cardLp);

        ImageView avatar = new ImageView(this);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.setImageResource(R.drawable.ic_cafenet_logo);
        avatar.setClipToOutline(true);
        avatar.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        card.addView(avatar, new LinearLayout.LayoutParams(dp(78), dp(78)));
        if (!igAvatarUrl.isEmpty()) loadImage(igAvatarUrl, avatar);

        TextView name = new TextView(this);
        name.setText(igProfileName.isEmpty() ? CHANNEL_NAME : igProfileName);
        name.setTextColor(cText());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(8), 0, 0);
        card.addView(name);

        TextView handle = new TextView(this);
        handle.setText("@" + IG_USER
                + (igFollowers.isEmpty() ? ""
                        : "  •  " + igFollowers + " دنبال‌کننده"));
        handle.setTextColor(cSecondary());
        handle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        handle.setGravity(Gravity.CENTER);
        card.addView(handle);

        if (!igBio.isEmpty()) {
            TextView bio = new TextView(this);
            bio.setText(igBio);
            bio.setTextColor(cText());
            bio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            bio.setGravity(Gravity.CENTER);
            bio.setPadding(dp(8), dp(6), dp(8), 0);
            card.addView(bio);
        }
        igContainer.addView(card);

        if (igPosts.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(igLoading
                    ? "در حال گرفتن پست‌های اینستاگرام…"
                    : "پست‌ها گرفته نشد. اینترنت را بررسی کنید و دوباره تلاش کنید.");
            empty.setTextColor(cSecondary());
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(24), dp(16), dp(8));
            igContainer.addView(empty);
            if (!igLoading) {
                Button retry = new Button(this);
                retry.setText("تلاش دوباره");
                retry.setTextColor(0xFFDD2A7B);
                retry.setBackgroundColor(Color.TRANSPARENT);
                retry.setOnClickListener(v -> loadInstagram(true));
                igContainer.addView(retry);
                Button web = new Button(this);
                web.setText("باز کردن صفحه‌ی اینستاگرام داخل برنامه");
                web.setTextColor(cAccent());
                web.setBackgroundColor(Color.TRANSPARENT);
                web.setOnClickListener(v -> showInstagramWeb());
                igContainer.addView(web);
            }
            return;
        }

        for (Post post : igPosts) {
            igContainer.addView(igPostView(post));
        }
    }

    private View igPostView(Post post) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cBubble());
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        card.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(2), dp(5), dp(2), dp(5));
        card.setLayoutParams(lp);

        // Header: icon + handle + date
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(12), dp(9), dp(12), dp(9));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_cafenet_logo);
        head.addView(icon, new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView handle = new TextView(this);
        handle.setText("  " + IG_USER);
        handle.setTextColor(cText());
        handle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        handle.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(handle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (post.timestamp > 0) {
            TextView date = new TextView(this);
            date.setText(new SimpleDateFormat("d MMMM yyyy",
                    new Locale("fa")).format(new Date(post.timestamp)));
            date.setTextColor(cSecondary());
            date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            head.addView(date);
        }
        card.addView(head);

        if (!post.video.isEmpty()) {
            String poster = post.images.isEmpty() ? "" : post.images.get(0);
            card.addView(videoPlayer(post, poster));
        } else if (!post.images.isEmpty()) {
            card.addView(photoGrid(post.images));
        }

        if (!post.plain.isEmpty()) {
            TextView caption = new TextView(this);
            caption.setText(post.plain);
            caption.setTextColor(cText());
            caption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            caption.setLineSpacing(dp(3), 1f);
            caption.setTextIsSelectable(true);
            caption.setPadding(dp(13), dp(10), dp(13), dp(2));
            card.addView(caption);
        }

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(12), dp(2), dp(6), dp(6));
        TextView meta = new TextView(this);
        StringBuilder metaText = new StringBuilder();
        if (!post.likes.isEmpty()) metaText.append("❤️ ").append(post.likes);
        if (!post.comments.isEmpty()) {
            if (metaText.length() > 0) metaText.append("   ");
            metaText.append("💬 ").append(post.comments);
        }
        meta.setText(metaText.toString());
        meta.setTextColor(cSecondary());
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        footer.addView(meta, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        footer.addView(footerAction(R.drawable.ic_copy, "کپی", cSecondary(),
                v -> copyText(post.plain + "\n\n" + post.link)));
        footer.addView(footerAction(R.drawable.ic_share, "اشتراک‌گذاری",
                0xFFDD2A7B, v -> sharePost(post)));
        Button menu = new Button(this);
        menu.setText("⋯");
        menu.setTextColor(cSecondary());
        menu.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        menu.setBackgroundColor(Color.TRANSPARENT);
        menu.setPadding(dp(4), 0, dp(4), 0);
        menu.setMinWidth(dp(32));
        menu.setMinimumWidth(dp(32));
        menu.setOnClickListener(v -> showIgPostMenu(post));
        footer.addView(menu);
        card.addView(footer);
        return card;
    }

    private void showIgPostMenu(Post post) {
        String[] items = {"کپی متن", "اشتراک‌گذاری",
                "باز کردن در اینستاگرام", "کپی لینک پست"};
        new AlertDialog.Builder(this)
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            copyText(post.plain + "\n\n" + post.link);
                            break;
                        case 1:
                            sharePost(post);
                            break;
                        case 2:
                            openUrl(post.link);
                            break;
                        default:
                            copyText(post.link);
                    }
                })
                .show();
    }

    // Embedded viewer-mirror fallback (used only when no native route
    // returns posts). Navigation is locked to the mirror + Instagram
    // media hosts; everything else (ads, popups) is refused.
    private final String[] igWebMirrors = {
            "https://dumpor.io/v/" + IG_USER,
            "https://greatfon.com/v/" + IG_USER,
            "https://smihub.com/v/" + IG_USER,
            "https://imginn.com/" + IG_USER + "/"};
    private int igWebMirrorIndex = 0;

    private void setupInstagramWebView() {
        WebSettings settings = igWebView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportMultipleWindows(false);
        settings.setUserAgentString(
                "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36");
        igWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                                                    WebResourceRequest request) {
                String host = request.getUrl().getHost();
                if (host == null) return true;
                boolean allowed = host.endsWith("dumpor.io")
                        || host.endsWith("greatfon.com")
                        || host.endsWith("smihub.com")
                        || host.endsWith("imginn.com")
                        || host.endsWith("picnob.com")
                        || host.endsWith("pixwox.com")
                        || host.endsWith("instagram.com")
                        || host.endsWith("cdninstagram.com")
                        || host.endsWith("fbcdn.net");
                return !allowed;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(
                        "(function(){var css='body>header,body>footer,iframe"
                                + "{display:none!important}';"
                                + "var st=document.createElement('style');"
                                + "st.textContent=css;"
                                + "document.head.appendChild(st);})()",
                        null);
                if (currentTab == 1 && igWebShown) {
                    setStatus("صفحه‌ی اینستاگرام • "
                            + new SimpleDateFormat("HH:mm",
                                    Locale.getDefault()).format(new Date()));
                }
            }

            @Override
            public void onReceivedError(WebView view,
                                        WebResourceRequest request,
                                        android.webkit.WebResourceError error) {
                if (!request.isForMainFrame()) return;
                if (igWebMirrorIndex + 1 < igWebMirrors.length) {
                    igWebMirrorIndex++;
                    view.loadUrl(igWebMirrors[igWebMirrorIndex]);
                } else if (currentTab == 1) {
                    igWebShown = false;
                    applyTabUi();
                    renderInstagram();
                    setStatus("صفحه‌ی اینستاگرام باز نشد؛ اینترنت را بررسی کنید "
                            + "و دوباره تلاش کنید.");
                }
            }
        });
    }

    private void showInstagramWeb() {
        igWebShown = true;
        applyTabUi();
        if (igWebView != null && igWebView.getUrl() == null) {
            igWebMirrorIndex = 0;
            igWebView.loadUrl(igWebMirrors[0]);
        }
    }

    private void saveIgCache(Result r) {
        pool.execute(() -> {
            try {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putInt("ig_cache_kind", r.route.kind)
                        .putString("ig_name", igProfileName)
                        .putString("ig_bio", igBio)
                        .putString("ig_followers", igFollowers)
                        .putString("ig_avatar", igAvatarUrl)
                        .apply();
                try (FileOutputStream fos = new FileOutputStream(
                        new File(getFilesDir(), "ig_cache_body.txt"))) {
                    fos.write(r.body.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) { }
        });
    }

    private void loadIgCache() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            igProfileName = prefs.getString("ig_name", "");
            igBio = prefs.getString("ig_bio", "");
            igFollowers = prefs.getString("ig_followers", "");
            igAvatarUrl = prefs.getString("ig_avatar", "");
            File f = new File(getFilesDir(), "ig_cache_body.txt");
            if (!f.exists()) return;
            int kind = prefs.getInt("ig_cache_kind", KIND_IG_JSON);
            byte[] bytes = new byte[(int) Math.min(f.length(), 4_000_000)];
            try (FileInputStream fis = new FileInputStream(f)) {
                int read = 0;
                while (read < bytes.length) {
                    int n = fis.read(bytes, read, bytes.length - read);
                    if (n == -1) break;
                    read += n;
                }
            }
            List<Post> cached = parse(kind,
                    new String(bytes, StandardCharsets.UTF_8));
            Set<String> seen = new HashSet<>();
            for (Post post : cached) {
                String key = !post.link.isEmpty() ? post.link
                        : String.valueOf(post.id);
                if (seen.add(key)) igPosts.add(post);
            }
            if (!igPosts.isEmpty()) renderInstagram();
        } catch (Exception ignored) { }
    }

    // -------------------------------------------------------------- rendering

    private void renderAll(boolean scrollToBottom) {
        long latest = 0;
        for (Post p : posts) if (p.id > latest) latest = p.id;
        if (latest > 0) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putLong(NewPostReceiver.PREF_LAST_POST, latest).apply();
        }
        container.removeAllViews();
        if (posts.size() >= 3) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER);
            row.setPadding(0, dp(6), 0, dp(10));
            if (loadOlderButton.getParent() != null) {
                ((ViewGroup) loadOlderButton.getParent())
                        .removeView(loadOlderButton);
            }
            loadOlderButton.setVisibility(View.VISIBLE);
            row.addView(loadOlderButton, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
            container.addView(row);
        }

        String lastDay = "";
        for (int i = posts.size() - 1; i >= 0; i--) { // oldest -> newest
            Post p = posts.get(i);
            String day = dayLabel(p.timestamp);
            if (!day.isEmpty() && !day.equals(lastDay)) {
                container.addView(datePill(day));
                lastDay = day;
            }
            container.addView(postBubble(p));
        }

        if (scrollToBottom) {
            scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
        }
    }

    private String dayLabel(long timestamp) {
        if (timestamp <= 0) return "";
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(timestamp);
        Calendar today = Calendar.getInstance();
        Calendar yesterday = Calendar.getInstance();
        yesterday.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(cal, today)) return "امروز";
        if (sameDay(cal, yesterday)) return "دیروز";
        return new SimpleDateFormat("yyyy/MM/dd", Locale.getDefault())
                .format(new Date(timestamp));
    }

    private boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    private View datePill(String label) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(8), 0, dp(8));
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(14), dp(4), dp(14), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cPill());
        bg.setCornerRadius(dp(14));
        tv.setBackground(bg);
        row.addView(tv);
        return row;
    }

    private View postBubble(Post p) {
        LinearLayout bubble = new LinearLayout(this);
        bubble.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cBubble());
        float r = dp(18);
        // Telegram-style corners: small radius on the tail side (bottom-end).
        bg.setCornerRadii(new float[]{r, r, r, r, dp(6), dp(6), r, r});
        bubble.setBackground(bg);
        bubble.setClipToOutline(true);
        bubble.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        bubble.setElevation(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(42), 0, dp(2), dp(8));
        bubble.setLayoutParams(lp);
        bubble.setOnLongClickListener(v -> { showPostMenu(p); return true; });

        List<String> photos = new ArrayList<>(p.images);
        String poster = "";
        if (!p.video.isEmpty() && !photos.isEmpty()) {
            poster = photos.remove(0);
        }

        if (!p.video.isEmpty()) {
            bubble.addView(videoPlayer(p, poster));
        }
        if (!photos.isEmpty()) {
            bubble.addView(photoGrid(photos));
        }

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(8), dp(12), dp(2));

        TextView channel = new TextView(this);
        channel.setText(CHANNEL_NAME);
        channel.setTextColor(cAccent());
        channel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        channel.setTypeface(Typeface.DEFAULT_BOLD);
        body.addView(channel);

        if (!p.docName.isEmpty()) {
            body.addView(documentCard(p));
        }

        if (!p.html.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText(Html.fromHtml(normalizeHtml(p.html),
                    Html.FROM_HTML_MODE_LEGACY));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            tv.setTextColor(cText());
            tv.setLineSpacing(0, 1.3f);
            tv.setPadding(0, dp(3), 0, 0);
            tv.setTextIsSelectable(true);
            tv.setMovementMethod(LinkMovementMethod.getInstance());
            tv.setLinkTextColor(cAccent());
            body.addView(tv);
        }

        if (!p.reactions.isEmpty()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(8), 0, 0);
            for (String reaction : p.reactions) {
                TextView chip = new TextView(this);
                chip.setText(reaction);
                chip.setTextColor(cText());
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                chip.setPadding(dp(10), dp(3), dp(10), dp(3));
                GradientDrawable chipBg = new GradientDrawable();
                chipBg.setColor(cChip());
                chipBg.setCornerRadius(dp(14));
                chip.setBackground(chipBg);
                LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                chipLp.setMargins(0, 0, dp(6), 0);
                row.addView(chip, chipLp);
            }
            body.addView(row);
        }
        bubble.addView(body);

        // Footer: views + time, like Telegram.
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(12), dp(2), dp(6), dp(6));

        TextView meta = new TextView(this);
        StringBuilder metaText = new StringBuilder();
        if (!p.views.isEmpty()) metaText.append("👁 ").append(p.views);
        if (!p.timeText.isEmpty()) {
            if (metaText.length() > 0) metaText.append("   ");
            metaText.append(p.timeText);
        }
        meta.setText(metaText.toString());
        meta.setTextColor(cSecondary());
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        footer.addView(meta, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Visible copy / share actions next to every post, like Telegram.
        footer.addView(footerAction(R.drawable.ic_copy, "کپی", cSecondary(),
                v -> copyText(p.plain + "\n\n" + p.link)));
        footer.addView(footerAction(R.drawable.ic_share, "اشتراک‌گذاری",
                cAccent(), v -> sharePost(p)));

        Button menu = new Button(this);
        menu.setText("⋯");
        menu.setTextColor(cSecondary());
        menu.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        menu.setBackgroundColor(Color.TRANSPARENT);
        menu.setPadding(dp(4), 0, dp(4), 0);
        menu.setMinWidth(dp(32));
        menu.setMinimumWidth(dp(32));
        menu.setOnClickListener(v -> showPostMenu(p));
        footer.addView(menu);
        bubble.addView(footer);

        return bubble;
    }

    private View photoGrid(List<String> photos) {
        if (photos.size() == 1) {
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setMinimumHeight(dp(160));
            iv.setMaxHeight(dp(460));
            iv.setBackgroundColor(darkTheme ? 0xFF1F2C3A : 0xFFE8ECF0);
            iv.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            iv.setOnClickListener(v -> showImage(photos.get(0)));
            loadImage(photos.get(0), iv);
            return iv;
        }
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < photos.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < Math.min(i + 2, photos.size()); j++) {
                final String url = photos.get(j);
                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackgroundColor(darkTheme ? 0xFF1F2C3A : 0xFFE8ECF0);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, dp(170), 1f);
                lp.setMargins(j == i ? 0 : dp(2), i == 0 ? 0 : dp(2), 0, 0);
                iv.setLayoutParams(lp);
                iv.setOnClickListener(v -> showImage(url));
                loadImage(url, iv);
                row.addView(iv);
            }
            grid.addView(row);
        }
        return grid;
    }

    private void showImage(String url) {
        Dialog dialog = new Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setBackgroundColor(Color.BLACK);
        iv.setOnClickListener(v -> dialog.dismiss());
        dialog.setContentView(iv);
        dialog.show();
        loadImage(url, iv);
    }

    private Button footerAction(int iconRes, String label, int color,
                                  View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(color);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setPadding(dp(6), dp(2), dp(6), dp(2));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        android.graphics.drawable.Drawable icon =
                getDrawable(iconRes).mutate();
        icon.setTint(color);
        b.setCompoundDrawablesWithIntrinsicBounds(icon, null, null, null);
        b.setCompoundDrawablePadding(dp(4));
        b.setOnClickListener(listener);
        return b;
    }

    private void sharePost(Post p) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, p.plain + "\n\n" + p.link);
        startActivity(Intent.createChooser(send, "اشتراک‌گذاری پیام"));
    }

    private void showPostMenu(Post p) {
        String[] items = {"کپی متن", "اشتراک‌گذاری", "باز کردن در تلگرام", "کپی لینک پیام"};
        new AlertDialog.Builder(this)
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            copyText(p.plain + "\n\n" + p.link);
                            break;
                        case 1: {
                            Intent send = new Intent(Intent.ACTION_SEND);
                            send.setType("text/plain");
                            send.putExtra(Intent.EXTRA_TEXT,
                                    p.plain + "\n\n" + p.link);
                            startActivity(Intent.createChooser(send,
                                    "اشتراک‌گذاری پیام"));
                            break;
                        }
                        case 2:
                            openTelegramPost(p.id);
                            break;
                        default:
                            copyText(p.link);
                    }
                })
                .show();
    }


    /** PDF/document attachment card; tapping opens the post in Telegram. */
    private View documentCard(Post p) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cChip());
        bg.setCornerRadius(dp(12));
        row.setBackground(bg);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.setMargins(0, dp(4), 0, dp(8));
        row.setLayoutParams(rowLp);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> openTelegramPost(p.id));

        TextView icon = new TextView(this);
        icon.setText("📄");
        icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        row.addView(icon);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(10), 0, dp(10), 0);
        TextView name = new TextView(this);
        name.setText(p.docName);
        name.setTextColor(cAccent());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        texts.addView(name);
        TextView extra = new TextView(this);
        extra.setText((p.docSize.isEmpty() ? "" : p.docSize + " • ")
                + "برای دانلود بزنید");
        extra.setTextColor(cSecondary());
        extra.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        texts.addView(extra);
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(this);
        arrow.setText("⬇");
        arrow.setTextColor(cAccent());
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        row.addView(arrow);
        return row;
    }


    // ------------------------------------------------------------ join popup
    //
    // Shown at most once every three days, with a close button, so it
    // invites without annoying. No links are printed; each row opens
    // the matching app directly.

    private void maybeShowJoinPopup() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        long last = prefs.getLong("join_popup_last", 0);
        long now = System.currentTimeMillis();
        if (now - last < 3L * 24L * 60L * 60L * 1000L) return;
        prefs.edit().putLong("join_popup_last", now).apply();
        ui.postDelayed(this::showJoinPopup, 2500);
    }

    private void showJoinPopup() {
        if (isFinishing()) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        box.setPadding(dp(20), dp(14), dp(20), dp(18));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("عضو کانال‌های کافی‌نت طلوع شوید");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(cText());
        topRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        close.setTextColor(cSecondary());
        close.setPadding(dp(10), dp(4), dp(4), dp(4));
        topRow.addView(close);
        box.addView(topRow);

        TextView subtitle = new TextView(this);
        subtitle.setText("برای دیدن تازه‌ترین اطلاعیه‌ها و ثبت‌نام‌ها، "
                + "در کانال‌های ما عضو شوید:");
        subtitle.setTextColor(cSecondary());
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        subtitle.setPadding(0, dp(8), 0, dp(14));
        box.addView(subtitle);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(box)
                .create();
        close.setOnClickListener(v -> dialog.dismiss());

        box.addView(joinRow(R.drawable.ic_logo_telegram, "کانال تلگرام", () -> {
            dialog.dismiss();
            openTelegram();
        }));
        box.addView(joinRow(R.drawable.ic_logo_instagram, "پیج اینستاگرام", () -> {
            dialog.dismiss();
            openInstagram();
        }));
        box.addView(joinRow(R.drawable.ic_logo_eitaa, "کانال ایتا", () -> {
            dialog.dismiss();
            openUrl("https://eitaa.com/cafenet55");
        }));
        box.addView(joinRow(0, "وبسایت ما", () -> {
            dialog.dismiss();
            openUrl("https://cafenet55.github.io/");
        }));

        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(cHeader()));
        }
    }

    private View joinRow(int iconRes, String label,
                           Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cChip());
        bg.setCornerRadius(dp(14));
        row.setBackground(bg);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(10));
        row.setLayoutParams(lp);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(v -> action.run());

        if (iconRes != 0) {
            ImageView icon = new ImageView(this);
            icon.setImageResource(iconRes);
            icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            icon.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            icon.setClipToOutline(true);
            row.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        } else {
            TextView icon = new TextView(this);
            icon.setText("🌐");
            icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(0xFF16A34A);
            icon.setBackground(circle);
            icon.setGravity(Gravity.CENTER);
            row.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        }

        TextView text = new TextView(this);
        text.setText(label);
        text.setTextColor(cText());
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setPadding(dp(12), 0, 0, 0);
        row.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = new TextView(this);
        arrow.setText("‹");
        arrow.setTextColor(cSecondary());
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        row.addView(arrow);
        return row;
    }

    private void copyText(String text) {
        ClipboardManager cm = (ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(CHANNEL, text));
            Toast.makeText(this, "کپی شد", Toast.LENGTH_SHORT).show();
        }
    }

    private void openTelegram() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("tg://resolve?domain=" + CHANNEL)));
        } catch (Exception e) {
            openUrl(TARGET.replace("/s/", "/"));
        }
    }

    private void openTelegramPost(long postId) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                    "tg://resolve?domain=" + CHANNEL + "&post=" + postId)));
        } catch (Exception e) {
            openUrl("https://t.me/" + CHANNEL + "/" + postId);
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "برنامه‌ای برای باز کردن این لینک پیدا نشد",
                    Toast.LENGTH_SHORT).show();
        }
    }


    // ------------------------------------------------------- in-app browser
    //
    // Registration links open inside the app. The page is fetched through
    // the same relay routes as the channel (direct, public proxies,
    // translate proxy, optional private relay), first answer wins, then
    // rendered in a WebView with the original address as base so images,
    // styles and form actions resolve against the real site.

    private CharSequence interceptLinks(CharSequence text) {
        if (!(text instanceof Spanned)) return text;
        Spannable spannable = new android.text.SpannableStringBuilder(text);
        URLSpan[] spans = spannable.getSpans(0, spannable.length(),
                URLSpan.class);
        for (URLSpan span : spans) {
            int start = spannable.getSpanStart(span);
            int end = spannable.getSpanEnd(span);
            String url = span.getURL();
            spannable.removeSpan(span);
            spannable.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    openLink(url);
                }
            }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return spannable;
    }

    private void openLink(String url) {
        if (url == null || url.isEmpty()) return;
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("tg://") || lower.contains("t.me/")
                || lower.contains("telegram.me/")) {
            openUrl(url);
            return;
        }
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            openInAppBrowser(url);
        } else {
            openUrl(url);
        }
    }

    private void openInAppBrowser(String url) {
        ensureBrowser();
        browserUrl = url;
        browserOverlay.setVisibility(View.VISIBLE);
        if (scrollView != null) scrollView.setVisibility(View.GONE);
        if (joinButton != null) joinButton.setVisibility(View.GONE);
        browserTitle.setText(hostOf(url));
        loadViaRelays(url);
    }

    private String hostOf(String url) {
        try {
            String host = new URL(url).getHost();
            return host == null ? url : host;
        } catch (Exception e) {
            return url;
        }
    }

    private void ensureBrowser() {
        if (browserOverlay != null) {
            if (browserOverlay.getParent() == null && rootView != null) {
                rootView.addView(browserOverlay,
                        new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            }
            return;
        }
        browserOverlay = new LinearLayout(this);
        browserOverlay.setOrientation(LinearLayout.VERTICAL);
        browserOverlay.setBackgroundColor(cBg());
        browserOverlay.setVisibility(View.GONE);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(cHeader());
        bar.setElevation(dp(3));
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));

        Button close = headerButton("✕");
        close.setOnClickListener(v -> closeBrowser());
        bar.addView(close);

        browserTitle = new TextView(this);
        browserTitle.setTextColor(cText());
        browserTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        browserTitle.setTypeface(Typeface.DEFAULT_BOLD);
        browserTitle.setSingleLine(true);
        browserTitle.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        bar.addView(browserTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button reload = headerButton("⟳");
        reload.setOnClickListener(v -> loadViaRelays(browserUrl));
        bar.addView(reload);

        Button external = headerButton("↗");
        external.setOnClickListener(v -> openUrl(browserUrl));
        bar.addView(external);
        browserOverlay.addView(bar);

        browserProgress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        browserProgress.setIndeterminate(true);
        browserOverlay.addView(browserProgress,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        browserWebView = new WebView(this);
        WebSettings settings = browserWebView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        browserWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                    WebResourceRequest request) {
                String target = request.getUrl().toString();
                String lower = target.toLowerCase(Locale.ROOT);
                if (lower.startsWith("http://")
                        || lower.startsWith("https://")) {
                    browserUrl = target;
                    browserTitle.setText(hostOf(target));
                    loadViaRelays(target);
                    return true;
                }
                openUrl(target);
                return true;
            }
        });
        browserOverlay.addView(browserWebView,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        if (rootView != null) {
            rootView.addView(browserOverlay, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
    }

    private void closeBrowser() {
        if (browserOverlay != null) {
            browserOverlay.setVisibility(View.GONE);
        }
        if (scrollView != null) scrollView.setVisibility(View.VISIBLE);
        if (joinButton != null) joinButton.setVisibility(View.VISIBLE);
        if (browserWebView != null) browserWebView.stopLoading();
    }

    private List<String> pageRoutes(String url) {
        String enc = urlEncode(url);
        List<String> routes = new ArrayList<>();
        String relay = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(PREF_RELAY, "");
        if (relay != null && !relay.trim().isEmpty()) {
            String r = relay.trim();
            routes.add(r.contains("{url}") ? r.replace("{url}", enc)
                    : r + enc);
        }
        routes.add(url);
        routes.add("https://api.allorigins.win/raw?url=" + enc);
        routes.add("https://codetabs.io/v1/proxy?quest=" + enc);
        routes.add("https://api.codetabs.com/v1/proxy?quest=" + enc);
        routes.add("https://api.cors.lol/?url=" + enc);
        routes.add("https://corsproxy.io/?url=" + enc);
        try {
            URL parsed = new URL(url);
            String host = parsed.getHost().replace(".", "-")
                    + ".translate.goog";
            String path = parsed.getPath().isEmpty() ? "/" : parsed.getPath();
            routes.add("https://" + host + path
                    + "?_x_tr_sl=fa&_x_tr_tl=fa&_x_tr_hl=fa");
        } catch (Exception ignored) { }
        return routes;
    }

    private void loadViaRelays(String url) {
        if (url == null || url.isEmpty()) return;
        browserProgress.setVisibility(View.VISIBLE);
        pool.execute(() -> {
            String html = racePage(pageRoutes(url));
            ui.post(() -> {
                browserProgress.setVisibility(View.GONE);
                if (browserOverlay.getVisibility() != View.VISIBLE) return;
                if (html != null) {
                    String withBase = html;
                    String lower = html.toLowerCase(Locale.ROOT);
                    int head = lower.indexOf("<head");
                    int headEnd = head >= 0 ? lower.indexOf(">", head) : -1;
                    if (headEnd >= 0) {
                        withBase = html.substring(0, headEnd + 1)
                                + "<base href=\"" + url + "\">"
                                + html.substring(headEnd + 1);
                    }
                    browserWebView.loadDataWithBaseURL(url, withBase,
                            "text/html", "UTF-8", url);
                } else {
                    // Last resort: let the WebView try the address itself.
                    browserWebView.loadUrl(url);
                    Toast.makeText(this,
                            "صفحه از مسیرهای جایگزین باز نشد؛ تلاش مستقیم…",
                            Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private String racePage(List<String> routes) {
        ExecutorService racePool = Executors.newFixedThreadPool(
                Math.max(1, Math.min(routes.size(), 8)));
        ExecutorCompletionService<String> ecs =
                new ExecutorCompletionService<>(racePool);
        List<Future<String>> futures = new ArrayList<>();
        for (String route : routes) {
            Callable<String> task = () -> {
                String body = httpGet(route);
                if (body == null || body.length() < 300) return null;
                String lower = body.toLowerCase(Locale.ROOT);
                if (!lower.contains("<html") && !lower.contains("<body")
                        && !lower.contains("<!doctype")) return null;
                return body;
            };
            futures.add(ecs.submit(task));
        }
        String winner = null;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        try {
            for (int i = 0; i < routes.size(); i++) {
                long left = deadline - System.nanoTime();
                if (left <= 0) break;
                Future<String> f = ecs.poll(left, TimeUnit.NANOSECONDS);
                if (f == null) break;
                try {
                    String body = f.get();
                    if (body != null) { winner = body; break; }
                } catch (Exception ignored) { }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            for (Future<String> f : futures) f.cancel(true);
            racePool.shutdownNow();
        }
        return winner;
    }

    // ------------------------------------------------------------ video player
    //
    // Streaming an mp4 through public CORS proxies with MediaPlayer is
    // unreliable (no Range support, wrong content type, redirects), and
    // the direct Telegram CDN is filtered in Iran. So instead the app
    // downloads the file itself — trying the same proxy routes with
    // proper headers and progress — caches it, and plays the local file.
    // If every download route fails it falls back to streaming attempts.

    private static class VideoHolder {
        Post post;
        FrameLayout frame;
        VideoView videoView;
        ImageView poster;
        View playOverlay;
        LinearLayout loadingOverlay;
        TextView loadingText;
        ProgressBar loadingBar;
        Button playPause;
        SeekBar seek;
        TextView time;
        List<String[]> sources; // {display name, url}
        int index;
        int attempt;
        boolean streaming;
        boolean prepared;
        boolean downloading;
        volatile boolean cancelled;
        String currentUri = "";
        File localFile;
    }

    private View videoPlayer(Post p, String posterUrl) {
        VideoHolder h = new VideoHolder();
        h.post = p;
        h.sources = videoSources(p.video);
        File dir = new File(getCacheDir(), "videos");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        String key = p.id > 0 ? "post_" + p.id
                : "v_" + Math.abs(p.video.hashCode());
        h.localFile = new File(dir, key + ".mp4");

        h.frame = new FrameLayout(this);
        h.frame.setBackgroundColor(Color.BLACK);
        h.frame.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(250)));

        h.poster = new ImageView(this);
        h.poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        h.frame.addView(h.poster, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        if (!posterUrl.isEmpty()) loadImage(posterUrl, h.poster);

        // Big round play button, Telegram-style.
        FrameLayout playWrap = new FrameLayout(this);
        TextView playIcon = new TextView(this);
        playIcon.setText("▶");
        playIcon.setTextColor(Color.WHITE);
        playIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        playIcon.setGravity(Gravity.CENTER);
        playIcon.setPadding(dp(4), 0, 0, 0);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0x66000000);
        playIcon.setBackground(circle);
        FrameLayout.LayoutParams playLp = new FrameLayout.LayoutParams(dp(64), dp(64));
        playLp.gravity = Gravity.CENTER;
        playWrap.addView(playIcon, playLp);
        if (!p.duration.isEmpty()) {
            TextView dur = new TextView(this);
            dur.setText(p.duration);
            dur.setTextColor(Color.WHITE);
            dur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            dur.setPadding(dp(7), dp(2), dp(7), dp(2));
            GradientDrawable durBg = new GradientDrawable();
            durBg.setColor(0x99000000);
            durBg.setCornerRadius(dp(10));
            dur.setBackground(durBg);
            FrameLayout.LayoutParams durLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            durLp.gravity = Gravity.BOTTOM | Gravity.START;
            durLp.setMargins(dp(8), 0, 0, dp(8));
            playWrap.addView(dur, durLp);
        }
        h.playOverlay = playWrap;
        h.frame.addView(playWrap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        playWrap.setOnClickListener(v -> startVideo(h));

        // Download progress overlay.
        h.loadingOverlay = new LinearLayout(this);
        h.loadingOverlay.setOrientation(LinearLayout.VERTICAL);
        h.loadingOverlay.setGravity(Gravity.CENTER);
        h.loadingOverlay.setBackgroundColor(0x99000000);
        h.loadingOverlay.setPadding(dp(28), dp(16), dp(28), dp(16));
        h.loadingOverlay.setVisibility(View.GONE);
        ProgressBar spinner = new ProgressBar(this);
        h.loadingOverlay.addView(spinner);
        h.loadingText = new TextView(this);
        h.loadingText.setTextColor(Color.WHITE);
        h.loadingText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        h.loadingText.setGravity(Gravity.CENTER);
        h.loadingText.setPadding(0, dp(10), 0, dp(8));
        h.loadingOverlay.addView(h.loadingText);
        h.loadingBar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        h.loadingBar.setMax(100);
        h.loadingOverlay.addView(h.loadingBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView cancelHint = new TextView(this);
        cancelHint.setText("برای لغو، روی ویدیو بزنید");
        cancelHint.setTextColor(0xFFB0BEC5);
        cancelHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        cancelHint.setGravity(Gravity.CENTER);
        cancelHint.setPadding(0, dp(8), 0, 0);
        h.loadingOverlay.addView(cancelHint);
        h.loadingOverlay.setOnClickListener(v -> {
            h.cancelled = true;
            h.downloading = false;
            h.loadingOverlay.setVisibility(View.GONE);
            h.playOverlay.setVisibility(View.VISIBLE);
        });
        h.frame.addView(h.loadingOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        return h.frame;
    }

    private List<String[]> videoSources(String video) {
        List<String[]> sources = new ArrayList<>();
        String enc = urlEncode(video);
        String relay = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getString(PREF_RELAY, "").trim();
        if (!relay.isEmpty()) {
            sources.add(new String[]{"رله‌ی اختصاصی شما",
                    relay.contains("{url}") ? relay.replace("{url}", enc)
                            : relay + enc});
        }
        sources.add(new String[]{"allOrigins",
                "https://api.allorigins.win/raw?url=" + enc});
        sources.add(new String[]{"CodeTabs",
                "https://codetabs.io/v1/proxy?quest=" + enc});
        sources.add(new String[]{"cors.lol",
                "https://api.cors.lol/?url=" + enc});
        sources.add(new String[]{"مستقیم از CDN تلگرام", video});
        // Same file on the other Telegram CDN hosts.
        Matcher cdn = Pattern.compile("https://cdn(\\d)\\.telesco\\.pe/(.*)")
                .matcher(video);
        if (cdn.matches()) {
            for (int i = 1; i <= 5; i++) {
                if (!String.valueOf(i).equals(cdn.group(1))) {
                    sources.add(new String[]{"CDN تلگرام " + i,
                            "https://cdn" + i + ".telesco.pe/" + cdn.group(2)});
                }
            }
        }
        sources.add(new String[]{"CodeTabs.net",
                "https://codetabs.net/v1/proxy?quest=" + enc});
        sources.add(new String[]{"api.codetabs.com",
                "https://api.codetabs.com/v1/proxy?quest=" + enc});
        sources.add(new String[]{"corsproxy.io",
                "https://corsproxy.io/?url=" + enc});
        sources.add(new String[]{"cors.workers.dev",
                "https://test.cors.workers.dev/?" + video});
        sources.add(new String[]{"cors.eu.org",
                "https://cors.eu.org/" + video});
        return sources;
    }

    private void startVideo(VideoHolder h) {
        if (h.downloading) return;
        if (h.videoView != null && h.prepared) {
            toggleVideo(h, true);
            return;
        }
        if (h.localFile.exists() && h.localFile.length() > 20000) {
            createPlayer(h);
            playLocal(h);
            return;
        }
        h.cancelled = false;
        h.downloading = true;
        h.playOverlay.setVisibility(View.GONE);
        h.loadingOverlay.setVisibility(View.VISIBLE);
        h.loadingBar.setProgress(0);
        h.loadingText.setText("در حال آماده‌سازی ویدیو…");
        pool.execute(() -> {
            String usedSource = downloadVideo(h);
            ui.post(() -> {
                h.downloading = false;
                h.loadingOverlay.setVisibility(View.GONE);
                if (h.cancelled) {
                    h.playOverlay.setVisibility(View.VISIBLE);
                    return;
                }
                if (usedSource != null) {
                    setStatus("ویدیو آماده شد.");
                    createPlayer(h);
                    playLocal(h);
                } else {
                    // Last resort: try streaming each source directly.
                    setStatus("دانلود ویدیو نشد؛ در حال تلاش برای پخش مستقیم…");
                    h.streaming = true;
                    h.index = 0;
                    createPlayer(h);
                    playStreamCandidate(h);
                }
            });
        });
    }

    /** Returns the name of the source that worked, or null. */
    private String downloadVideo(VideoHolder h) {
        File tmp = new File(h.localFile.getParentFile(),
                h.localFile.getName() + ".part");
        for (String[] source : h.sources) {
            if (h.cancelled) return null;
            ui.post(() -> h.loadingText.setText(
                    "در حال گرفتن ویدیو…"));
            if (downloadToFile(h, source[1], tmp) && isMp4(tmp)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.renameTo(h.localFile);
                return source[0];
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        return null;
    }

    private boolean downloadToFile(VideoHolder h, String url, File out) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 "
                            + "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36");
            conn.setRequestProperty("Accept", "video/mp4,video/*,*/*");
            conn.setRequestProperty("Referer", "https://t.me/");
            conn.setRequestProperty("Origin", "https://t.me");
            conn.setRequestProperty("Accept-Encoding", "identity");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return false;
            String type = conn.getContentType();
            if (type != null && type.contains("text/html")) return false;
            long total = conn.getContentLengthLong();
            long done = 0;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
            long lastUpdate = 0;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (h.cancelled) return false;
                    if (System.nanoTime() > deadline) return false;
                    fos.write(buf, 0, n);
                    done += n;
                    if (done > 150_000_000L) return false;
                    long now = System.currentTimeMillis();
                    if (now - lastUpdate > 250) {
                        lastUpdate = now;
                        final long d = done;
                        ui.post(() -> {
                            if (total > 0) {
                                int pct = (int) (d * 100 / total);
                                h.loadingBar.setProgress(pct);
                                h.loadingText.setText("در حال دانلود ویدیو… "
                                        + pct + "٪  (" + (d / 1024) + " KB)");
                            } else {
                                h.loadingText.setText("در حال دانلود ویدیو… "
                                        + (d / 1024) + " KB");
                            }
                        });
                    }
                }
            }
            return done > 20000;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private boolean isMp4(File f) {
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] head = new byte[12];
            int read = fis.read(head);
            if (read < 8) return false;
            String box = new String(head, 4, 4, StandardCharsets.US_ASCII);
            return box.equals("ftyp") || box.equals("moov")
                    || box.equals("mdat") || box.equals("free");
        } catch (Exception e) {
            return false;
        }
    }

    private void createPlayer(VideoHolder h) {
        if (h.videoView != null) return;
        h.videoView = new VideoView(this);
        FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        vlp.gravity = Gravity.CENTER;
        h.frame.addView(h.videoView, 1, vlp);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setBackgroundColor(0x66000000);
        controls.setPadding(dp(6), dp(2), dp(6), dp(2));

        h.playPause = new Button(this);
        h.playPause.setText("⏸");
        h.playPause.setTextColor(Color.WHITE);
        h.playPause.setBackgroundColor(Color.TRANSPARENT);
        h.playPause.setMinWidth(dp(44));
        h.playPause.setMinimumWidth(dp(44));
        h.playPause.setOnClickListener(v -> toggleVideo(h, false));
        controls.addView(h.playPause);

        h.seek = new SeekBar(this);
        h.seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress,
                                                      boolean fromUser) {
                if (fromUser && h.prepared) h.videoView.seekTo(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { }
            @Override public void onStopTrackingTouch(SeekBar sb) { }
        });
        controls.addView(h.seek, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        h.time = new TextView(this);
        h.time.setText("0:00");
        h.time.setTextColor(Color.WHITE);
        h.time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        controls.addView(h.time);

        Button full = new Button(this);
        full.setText("⛶");
        full.setTextColor(Color.WHITE);
        full.setBackgroundColor(Color.TRANSPARENT);
        full.setMinWidth(dp(44));
        full.setMinimumWidth(dp(44));
        full.setOnClickListener(v -> showFullscreen(h));
        controls.addView(full);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.BOTTOM;
        h.frame.addView(controls, clp);

        h.videoView.setOnClickListener(v -> toggleVideo(h, false));
        h.videoView.setOnPreparedListener(mp -> {
            h.prepared = true;
            h.poster.setVisibility(View.GONE);
            h.playOverlay.setVisibility(View.GONE);
            h.loadingOverlay.setVisibility(View.GONE);
            h.seek.setMax(h.videoView.getDuration());
            pauseOtherVideo(h);
            h.videoView.start();
            h.playPause.setText("⏸");
            updateVideoProgress(h);
        });
        h.videoView.setOnCompletionListener(mp -> {
            h.playOverlay.setVisibility(View.VISIBLE);
            h.playPause.setText("▶");
            h.videoView.seekTo(0);
        });
        h.videoView.setOnErrorListener((mp, what, extra) -> {
            h.prepared = false;
            if (h.streaming && h.index + 1 < h.sources.size()) {
                h.index++;
                playStreamCandidate(h);
            } else {
                if (!h.streaming && h.localFile.exists()) {
                    // Corrupt cache; force a fresh download next tap.
                    //noinspection ResultOfMethodCallIgnored
                    h.localFile.delete();
                }
                h.playOverlay.setVisibility(View.VISIBLE);
                h.playPause.setText("▶");
                Toast.makeText(this,
                        "ویدیو پخش نشد؛ اینترنت را بررسی کنید و "
                                + "دوباره روی پخش بزنید",
                        Toast.LENGTH_LONG).show();
            }
            return true;
        });
    }

    private void playLocal(VideoHolder h) {
        h.streaming = false;
        h.prepared = false;
        h.currentUri = Uri.fromFile(h.localFile).toString();
        pauseOtherVideo(h);
        h.videoView.setVideoPath(h.localFile.getAbsolutePath());
        h.videoView.requestFocus();
    }

    private void playStreamCandidate(VideoHolder h) {
        if (h.index >= h.sources.size()) {
            h.playOverlay.setVisibility(View.VISIBLE);
            Toast.makeText(this, "ویدیو پخش نشد", Toast.LENGTH_LONG).show();
            return;
        }
        h.prepared = false;
        final int attempt = ++h.attempt;
        String[] source = h.sources.get(h.index);
        setStatus("در حال تلاش برای پخش ویدیو…");
        pauseOtherVideo(h);
        h.currentUri = source[1];
        Map<String, String> headers = new java.util.HashMap<>();
        headers.put("User-Agent",
                "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36");
        headers.put("Referer", "https://t.me/");
        h.videoView.setVideoURI(Uri.parse(source[1]), headers);
        h.videoView.requestFocus();
        // Watchdog: a filtered route can hang forever without an error.
        ui.postDelayed(() -> {
            if (h.streaming && !h.prepared && h.attempt == attempt
                    && h.frame.isAttachedToWindow()) {
                h.index++;
                playStreamCandidate(h);
            }
        }, 9000);
    }

    private void pauseOtherVideo(VideoHolder h) {
        if (currentVideo != null && currentVideo != h.videoView
                && currentVideo.isPlaying()) {
            currentVideo.pause();
        }
        currentVideo = h.videoView;
    }

    private void toggleVideo(VideoHolder h, boolean forcePlay) {
        if (h.videoView == null || !h.prepared) return;
        if (h.videoView.isPlaying() && !forcePlay) {
            h.videoView.pause();
            h.playPause.setText("▶");
        } else {
            pauseOtherVideo(h);
            h.videoView.start();
            h.playOverlay.setVisibility(View.GONE);
            h.playPause.setText("⏸");
            updateVideoProgress(h);
        }
    }

    private void updateVideoProgress(VideoHolder h) {
        ui.postDelayed(() -> {
            if (h.videoView == null || !h.frame.isAttachedToWindow()) return;
            if (h.prepared) {
                int pos = h.videoView.getCurrentPosition();
                int dur = h.videoView.getDuration();
                h.seek.setProgress(pos);
                h.time.setText(formatMillis(pos) + " / " + formatMillis(dur));
            }
            if (h.videoView.isPlaying()) updateVideoProgress(h);
        }, 500);
    }

    private String formatMillis(int ms) {
        if (ms < 0) ms = 0;
        int totalSec = ms / 1000;
        return String.format(Locale.US, "%d:%02d", totalSec / 60, totalSec % 60);
    }

    private void showFullscreen(VideoHolder h) {
        if (h.videoView == null || !h.prepared) return;
        final int position = h.videoView.getCurrentPosition();
        final boolean wasPlaying = h.videoView.isPlaying();
        h.videoView.pause();
        h.playPause.setText("▶");

        Dialog dialog = new Dialog(this,
                android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.BLACK);
        VideoView vv = new VideoView(this);
        FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        vlp.gravity = Gravity.CENTER;
        frame.addView(vv, vlp);

        Button close = new Button(this);
        close.setText("✕");
        close.setTextColor(Color.WHITE);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        close.setBackgroundColor(0x66000000);
        FrameLayout.LayoutParams closeLp = new FrameLayout.LayoutParams(
                dp(52), dp(52));
        closeLp.gravity = Gravity.TOP | Gravity.END;
        closeLp.setMargins(0, dp(12), dp(12), 0);
        close.setOnClickListener(v -> dialog.dismiss());
        frame.addView(close, closeLp);

        vv.setOnClickListener(v -> {
            if (vv.isPlaying()) vv.pause(); else vv.start();
        });
        vv.setOnPreparedListener(mp -> {
            vv.seekTo(position);
            if (wasPlaying) vv.start();
        });
        if (h.streaming) {
            vv.setVideoURI(Uri.parse(h.currentUri));
        } else {
            vv.setVideoPath(h.localFile.getAbsolutePath());
        }

        dialog.setContentView(frame);
        Window window = dialog.getWindow();
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        dialog.setOnDismissListener(d -> {
            int pos = vv.getCurrentPosition();
            vv.stopPlayback();
            if (h.videoView != null) {
                h.videoView.seekTo(pos);
                if (wasPlaying) {
                    h.videoView.start();
                    h.playPause.setText("⏸");
                    updateVideoProgress(h);
                }
            }
        });
        dialog.show();
    }

    // ---------------------------------------------------------------- images

    private void loadImage(String url, ImageView target) {
        Bitmap cached = imageCache.get(url);
        if (cached != null) {
            target.setImageBitmap(cached);
            return;
        }
        pool.execute(() -> {
            List<String> candidates = new ArrayList<>();
            candidates.add(url);
            candidates.add("https://wsrv.nl/?url=" + urlEncode(url));
            candidates.add("https://api.allorigins.win/raw?url=" + urlEncode(url));
            candidates.add("https://codetabs.io/v1/proxy?quest=" + urlEncode(url));
            candidates.add("https://api.cors.lol/?url=" + urlEncode(url));
            for (String candidate : candidates) {
                Bitmap bmp = downloadBitmap(candidate);
                if (bmp != null) {
                    if (imageCache.size() > 60) imageCache.clear();
                    imageCache.put(url, bmp);
                    ui.post(() -> target.setImageBitmap(bmp));
                    return;
                }
            }
        });
    }

    private Bitmap downloadBitmap(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36");
            if (conn.getResponseCode() != 200) return null;
            byte[] bytes;
            try (InputStream in = conn.getInputStream();
                 java.io.ByteArrayOutputStream out =
                         new java.io.ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    if (out.size() > 8_000_000) return null;
                }
                bytes = out.toByteArray();
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= 1080) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ----------------------------------------------------------------- cache

    private void saveCache(Result r) {
        pool.execute(() -> {
            try {
                SharedPreferences.Editor e =
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit();
                e.putInt("cache_kind", r.route.kind);
                e.putLong("cache_time", System.currentTimeMillis());
                e.apply();
                try (FileOutputStream fos = new FileOutputStream(
                        new File(getFilesDir(), "cache_body.txt"))) {
                    fos.write(r.body.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) { }
        });
    }

    private boolean loadCache() {
        try {
            File f = new File(getFilesDir(), "cache_body.txt");
            if (!f.exists()) return false;
            SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            int kind = prefs.getInt("cache_kind", KIND_HTML);
            byte[] bytes = new byte[(int) Math.min(f.length(), 4_000_000)];
            try (FileInputStream fis = new FileInputStream(f)) {
                int read = 0;
                while (read < bytes.length) {
                    int n = fis.read(bytes, read, bytes.length - read);
                    if (n == -1) break;
                    read += n;
                }
            }
            List<Post> cached = parse(kind,
                    new String(bytes, StandardCharsets.UTF_8));
            if (cached.isEmpty()) return false;
            posts.clear();
            seenIds.clear();
            for (Post p : cached) {
                if (p.id == 0 || seenIds.add(p.id)) posts.add(p);
            }
            if (subtitleView != null) subtitleView.setText(subtitleText());
            renderAll(true);
            long t = prefs.getLong("cache_time", 0);
            String when = t > 0
                    ? new SimpleDateFormat("HH:mm", Locale.getDefault())
                            .format(new Date(t))
                    : "";
            setStatus("نسخه‌ی ذخیره‌شده" + (when.isEmpty() ? "" : " (" + when + ")")
                    + " • در حال بروزرسانی…");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // -------------------------------------------------------------- settings

    private void showSettings() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        EditText input = new EditText(this);
        input.setHint("https://your-relay.example/?url={url}");
        input.setText(prefs.getString(PREF_RELAY, ""));
        input.setSingleLine(false);
        int pad = dp(20);
        input.setPadding(pad, dp(12), pad, dp(12));

        new AlertDialog.Builder(this)
                .setTitle("رله‌ی اختصاصی (اختیاری)")
                .setMessage("اپ به‌صورت خودکار کانال تلگرام و صفحه‌ی اینستاگرام را باز می‌کند. "
                        + "اگر روزی باز نشدند، می‌توانید یک رله‌ی "
                        + "اختصاصی (مثلاً Cloudflare Worker رایگان؛ کدش در پوشه‌ی "
                        + "relay سورس پروژه هست) بسازید و آدرسش را اینجا بگذارید. "
                        + "در آدرس، {url} با لینک کانال جایگزین می‌شود؛ اگر {url} "
                        + "نباشد، لینک به انتهای آدرس اضافه می‌شود.")
                .setView(input)
                .setPositiveButton("ذخیره", (d, w) -> {
                    prefs.edit().putString(PREF_RELAY,
                            input.getText().toString().trim()).apply();
                    Toast.makeText(this, "ذخیره شد", Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("انصراف", null)
                .show();
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    @Override
    public void onBackPressed() {
        if (browserOverlay != null
                && browserOverlay.getVisibility() == View.VISIBLE) {
            if (browserWebView != null && browserWebView.canGoBack()) {
                browserWebView.goBack();
            } else {
                closeBrowser();
            }
            return;
        }
        if (currentTab == 1 && igWebShown && igWebView != null
                && igWebView.canGoBack()) {
            igWebView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (currentVideo != null && currentVideo.isPlaying()) {
            currentVideo.pause();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        pool.shutdownNow();
    }
}
