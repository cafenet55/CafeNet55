package ir.cafenet55.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks the channel in the background roughly every 45 minutes and
 * notifies the user when a newer post appears. Uses the same public
 * relay routes as the app, so it works without a VPN.
 */
public class NewPostReceiver extends BroadcastReceiver {
    static final String PREF_LAST_POST = "last_post_id";
    private static final String CHANNEL_ID = "new_posts";
    private static final long INTERVAL_MS = 45L * 60L * 1000L;

    static void schedule(Context context) {
        AlarmManager alarm =
                (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarm == null) return;
        PendingIntent pending = PendingIntent.getBroadcast(context, 7,
                new Intent(context, NewPostReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        alarm.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + INTERVAL_MS,
                INTERVAL_MS, pending);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            schedule(context);
            return;
        }
        PendingResult result = goAsync();
        new Thread(() -> {
            try {
                check(context);
            } finally {
                result.finish();
            }
        }, "new-post-check").start();
    }

    private void check(Context context) {
        String target = "https://t.me/s/CafeNet55";
        String[] routes = {
                "https://api.allorigins.win/raw?url=" + encode(target),
                "https://codetabs.io/v1/proxy?quest=" + encode(target),
                "https://telegram.me/s/CafeNet55",
                target,
        };
        for (String route : routes) {
            String body = httpGet(route);
            if (body == null || body.length() < 500) continue;
            Matcher m = Pattern.compile("data-post=\"CafeNet55/(\\d+)\"")
                    .matcher(body);
            long latest = 0;
            int latestStart = -1;
            while (m.find()) {
                long id = Long.parseLong(m.group(1));
                if (id > latest) {
                    latest = id;
                    latestStart = m.start();
                }
            }
            if (latest == 0) continue;

            SharedPreferences prefs =
                    context.getSharedPreferences("cafenet55",
                            Context.MODE_PRIVATE);
            long lastSeen = prefs.getLong(PREF_LAST_POST, 0);
            prefs.edit().putLong(PREF_LAST_POST, latest).apply();
            if (lastSeen > 0 && latest > lastSeen) {
                notifyNewPost(context, snippet(body, latestStart));
            }
            return;
        }
    }

    private String snippet(String body, int from) {
        if (from < 0) return "پست جدیدی در کانال منتشر شد";
        String chunk = body.substring(from,
                Math.min(body.length(), from + 8000));
        Matcher text = Pattern.compile(
                "tgme_widget_message_text[^>]*>(.*?)</div>",
                Pattern.DOTALL).matcher(chunk);
        if (!text.find()) return "پست جدیدی در کانال منتشر شد";
        String plain = text.group(1)
                .replaceAll("<[^>]+>", " ")
                .replace("&amp;", "&").replace("&quot;", "\"")
                .replaceAll("\\s+", " ").trim();
        if (plain.isEmpty()) return "پست جدیدی در کانال منتشر شد";
        return plain.length() > 120 ? plain.substring(0, 120) + "…" : plain;
    }

    private void notifyNewPost(Context context, String text) {
        NotificationManager manager = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "پست‌های جدید کانال",
                    NotificationManager.IMPORTANCE_DEFAULT);
            manager.createNotificationChannel(channel);
        }
        PendingIntent open = PendingIntent.getActivity(context, 0,
                new Intent(context, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        Notification notification = builder
                .setSmallIcon(R.drawable.ic_cafenet_logo)
                .setContentTitle("کافی‌نت طلوع سبزوار")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build();
        manager.notify(55, notification);
    }

    private String httpGet(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile)");
            if (conn.getResponseCode() < 200
                    || conn.getResponseCode() >= 300) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(),
                            StandardCharsets.UTF_8))) {
                char[] buffer = new char[8192];
                int read;
                while ((read = reader.read(buffer)) != -1) {
                    sb.append(buffer, 0, read);
                    if (sb.length() > 2_000_000) break;
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }
}
