// Optional private relay for the CafeNet55 app.
//
// Why: the app already tries several public routes (allOrigins, RSSHub,
// Jina Reader, ...). If those ever get filtered too, deploy this tiny
// Cloudflare Worker (free tier is plenty) and paste its URL into the
// app's settings (⚙) like:
//
//     https://YOUR-WORKER.workers.dev/?url={url}
//
// Deploy: dash.cloudflare.com -> Workers & Pages -> Create Worker ->
// paste this file -> Deploy. No build step, no dependencies.
//
// Safety: this relay ONLY fetches the CafeNet55 public preview pages,
// the @cafenet55 Instagram profile JSON, and Telegram/Instagram CDN
// media files (for inline video). It is not an open proxy, so
// strangers cannot abuse your Worker.

const ALLOWED =
  /^https:\/\/t\.me\/s\/CafeNet55(\?before=\d+)?$|^https:\/\/cdn\d\.telesco\.pe\/file\/.+$|^https:\/\/www\.instagram\.com\/api\/v1\/users\/web_profile_info\/\?username=cafenet55$|^https:\/\/[a-z0-9-]+\.cdninstagram\.com\/.+$|^https:\/\/scontent[a-z0-9-]*\.cdninstagram\.com\/.+$/;

export default {
  async fetch(request) {
    const url = new URL(request.url);
    const target = url.searchParams.get("url") || "https://t.me/s/CafeNet55";

    if (!ALLOWED.test(target)) {
      return new Response("Only the CafeNet55 channel preview is allowed.", {
        status: 403,
      });
    }

    const upstream = await fetch(target, {
      headers: {
        "User-Agent":
          "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 " +
          "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36",
        "Accept-Language": "fa,en;q=0.8",
        ...(target.includes("instagram.com/api")
          ? { "x-ig-app-id": "936619743392459" }
          : {}),
      },
      cf: { cacheTtl: 60, cacheEverything: true },
    });

    const headers = new Headers(upstream.headers);
    headers.set("Access-Control-Allow-Origin", "*");
    headers.set("Cache-Control", "public, max-age=60");
    return new Response(upstream.body, {
      status: upstream.status,
      headers,
    });
  },
};
