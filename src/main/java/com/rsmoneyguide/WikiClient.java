package com.rsmoneyguide;

import com.google.common.util.concurrent.RateLimiter;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** The feed and the on-demand reader share a request limit. No character data is sent. */
final class WikiClient
{
    private static final String API = "https://" + WikiMethod.HOST + "/api.php";
    private static final HttpUrl TABLE = HttpUrl.get(API
        + "?action=parse&page=Money_making_guide&prop=text&format=json&formatversion=2");
    // rvparse combines fresh rendered rates with the change window, but is deprecated by MediaWiki.
    // Fall back to action=parse and full revision checks if the wiki stops returning rendered HTML.
    private static final HttpUrl COMBINED = HttpUrl.get(API
        + "?action=query&titles=Money_making_guide&prop=revisions&rvprop=ids%7Ccontent&rvparse=1"
        + "&list=recentchanges&rcnamespace=0&rctype=edit%7Cnew%7Clog&rcprop=title%7Cids"
        + "&rclimit=" + WikiChanges.LIMIT + "&curtimestamp=1&format=json&formatversion=2");
    private static final long MAX_BYTES = 8L * 1024 * 1024;
    private final RateLimiter limiter = RateLimiter.create(1.0);
    private final OkHttpClient http;
    private final Gson gson;
    private Map<String, GuideRules> cache;
    private WikiChanges previous;
    private boolean combinedSupported = true;
    private volatile long retryAt;
    private volatile boolean closed;

    WikiClient(OkHttpClient http, Gson gson)
    {
        this.http = http.newBuilder().followRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(30, TimeUnit.SECONDS).build();
        this.gson = gson;
    }

    void close()
    {
        closed = true;
    }

    long retryAt()
    {
        return retryAt;
    }

    List<WikiMethod> refresh() throws IOException
    {
        return new Refresh().load();
    }

    // Each refresh owns its cancellation state, including any remaining continuation or source pages.
    final class Refresh
    {
        private volatile Call active;
        private volatile boolean cancelled;

        void cancel()
        {
            cancelled = true;
            Call call = active;
            if (call != null)
            {
                call.cancel();
            }
        }

        private JsonObject get(HttpUrl url) throws IOException
        {
            Call call = newCall(url);
            active = call;
            try
            {
                if (cancelled)
                {
                    throw new InterruptedIOException();
                }
                return execute(call);
            }
            finally
            {
                active = null;
            }
        }

        List<WikiMethod> load() throws IOException
        {
            if (cancelled || closed)
            {
                throw new InterruptedIOException();
            }
            if (cache == null)
            {
                cache = GuideRules.load();
            }

            JsonObject root = combinedSupported ? get(COMBINED) : null;
            String html = renderedTable(root);
            WikiChanges changes = null;
            if (html == null)
            {
                combinedSupported = false;
                html = get(TABLE).getAsJsonObject("parse").get("text").getAsString();
            }
            else
            {
                changes = WikiChanges.read(root);
            }
            List<WikiMethod> methods = WikiMethod.parse(html);
            if (methods.stream().noneMatch(WikiMethod::recurring)
                || methods.stream().noneMatch(m -> !m.recurring() && !m.supplies))
            {
                throw new IOException("Missing wiki table");
            }

            boolean incremental = changes != null && changes.covers(previous);
            Map<String, Long> expected = incremental ? new HashMap<>() : revisions(methods);
            Map<String, GuideRules> next = new HashMap<>();
            List<WikiMethod> changed = new ArrayList<>();
            for (WikiMethod method : methods)
            {
                GuideRules known = cache.get(method.name);
                long revision = incremental && known != null ? known.revision : expected.getOrDefault(method.name, -1L);
                if (changes != null)
                {
                    // A recent edit can be newer than a cached index page, including on the first check.
                    revision = Math.max(revision, changes.latest(method.name));
                }
                if (known != null && known.matches(revision, method.skills))
                {
                    method.requirements = known.requirements;
                    next.put(method.name, known);
                }
                else
                {
                    expected.put(method.name, revision);
                    changed.add(method);
                }
            }
            for (int i = 0; i < changed.size(); i += 40)
            {
                update(changed.subList(i, Math.min(changed.size(), i + 40)), expected, next);
            }
            if (cancelled || closed)
            {
                throw new InterruptedIOException();
            }
            // Don't skip the next index check if any source was missing or behind its advertised revision.
            cache = next;
            previous = next.size() == methods.size() ? changes : null;
            return methods;
        }

        private String renderedTable(JsonObject root)
        {
            if (root == null || !root.has("query"))
            {
                return null;
            }
            JsonObject query = root.getAsJsonObject("query");
            if (!query.has("pages") || query.getAsJsonArray("pages").size() != 1)
            {
                return null;
            }
            JsonObject page = query.getAsJsonArray("pages").get(0).getAsJsonObject();
            if (!page.has("revisions") || page.getAsJsonArray("revisions").size() != 1)
            {
                return null;
            }
            JsonObject rev = page.getAsJsonArray("revisions").get(0).getAsJsonObject();
            if (rev.has("slots"))
            {
                rev = rev.getAsJsonObject("slots").getAsJsonObject("main");
            }
            if (rev == null || !rev.has("content") || !rev.get("content").isJsonPrimitive())
            {
                return null;
            }
            String content = rev.get("content").getAsString();
            return content.stripLeading().startsWith("<") && content.contains("<table") ? content : null;
        }

        private Map<String, Long> revisions(List<WikiMethod> methods) throws IOException
        {
            Map<String, Long> ids = new HashMap<>();
            HttpUrl index = HttpUrl.get(API + "?action=query&generator=allpages&gapprefix=Money_making_guide%2F"
                + "&gaplimit=500&prop=info&format=json&formatversion=2");
            HttpUrl url = index;
            for (int page = 0; page < 20; page++)
            {
                JsonObject root = get(url);
                for (JsonElement element : root.getAsJsonObject("query").getAsJsonArray("pages"))
                {
                    JsonObject entry = element.getAsJsonObject();
                    String title = entry.get("title").getAsString();
                    if (title.startsWith(WikiMethod.PREFIX) && entry.has("lastrevid"))
                    {
                        ids.put(title.substring(WikiMethod.PREFIX.length()), entry.get("lastrevid").getAsLong());
                    }
                }
                if (!root.has("continue") || methods.stream().allMatch(m -> ids.containsKey(m.name)))
                {
                    return ids;
                }
                JsonObject cursor = root.getAsJsonObject("continue");
                url = index.newBuilder()
                    .addQueryParameter("gapcontinue", cursor.get("gapcontinue").getAsString())
                    .addQueryParameter("continue", cursor.get("continue").getAsString()).build();
            }
            throw new IOException("Too many wiki continuations");
        }

        private void update(List<WikiMethod> changed, Map<String, Long> revisions,
                            Map<String, GuideRules> next) throws IOException
        {
            Map<String, WikiMethod> byTitle = changed.stream()
                .collect(Collectors.toMap(m -> WikiMethod.PREFIX + m.name, m -> m));
            String titles = String.join("|", byTitle.keySet());
            HttpUrl url = HttpUrl.get(API + "?action=query&prop=revisions&rvprop=ids%7Ccontent"
                + "&rvslots=main&format=json&formatversion=2").newBuilder().addQueryParameter("titles", titles).build();
            for (JsonElement item : get(url).getAsJsonObject("query").getAsJsonArray("pages"))
            {
                JsonObject entry = item.getAsJsonObject();
                WikiMethod method = byTitle.get(entry.get("title").getAsString());
                if (method == null || !entry.has("revisions"))
                {
                    continue;
                }
                JsonObject rev = entry.getAsJsonArray("revisions").get(0).getAsJsonObject();
                long revision = rev.get("revid").getAsLong();
                // Index and raw content can have different cache ages. Never certify an older setup.
                if (revision < revisions.getOrDefault(method.name, -1L))
                {
                    continue;
                }
                String content = rev.getAsJsonObject("slots").getAsJsonObject("main").get("content").getAsString();
                GuideRules rules = GuideRules.update(cache.get(method.name), revision, content, method.skills);
                next.put(method.name, rules);
                method.requirements = rules.requirements;
            }
            for (WikiMethod method : changed)
            {
                if (method.requirements == null)
                {
                    method.requirements = new Requirements("", "Wiki details unavailable. Verify all requirements.");
                }
            }
        }
    }

    Call guideRequest(WikiMethod method)
    {
        HttpUrl url = HttpUrl.get(API).newBuilder().addQueryParameter("action", "parse")
            .addQueryParameter("page", WikiMethod.PREFIX + method.name)
            .addQueryParameter("prop", "text").addQueryParameter("redirects", "1")
            .addQueryParameter("format", "json").addQueryParameter("formatversion", "2").build();
        return newCall(url);
    }

    WikiArticle readGuide(Call call) throws IOException
    {
        JsonObject page = execute(call).getAsJsonObject("parse");
        if (page == null || !page.has("text"))
        {
            throw new IOException("Guide text unavailable");
        }
        return WikiArticle.parse(page.get("text").getAsString());
    }

    private Call newCall(HttpUrl url)
    {
        // Public requests can use RuneLite's HTTP cache and the wiki's shared cache for one minute.
        HttpUrl cached = url.newBuilder().addQueryParameter("maxage", "60")
            .addQueryParameter("smaxage", "60").build();
        Request request = new Request.Builder().url(cached)
            .header("User-Agent", "MoneyGuide/1.0.2 (RuneLite plugin; https://github.com/zharramadar/RSMoneyGuidePlugin)")
            .build();
        return http.newCall(request);
    }

    private void checkAllowed(Call call) throws IOException
    {
        if (closed || call.isCanceled())
        {
            throw new InterruptedIOException();
        }
        if (System.currentTimeMillis() < retryAt)
        {
            throw new IOException("Wiki requested a pause");
        }
    }

    private JsonObject execute(Call call) throws IOException
    {
        checkAllowed(call);
        limiter.acquire();
        checkAllowed(call);
        try (Response response = call.execute())
        {
            if (response.code() == 429 || response.code() == 503)
            {
                retryAt = retryTime(response.header("Retry-After"), System.currentTimeMillis());
            }
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null || body.contentLength() > MAX_BYTES
                || body.source().request(MAX_BYTES + 1))
            {
                throw new IOException("Wiki response rejected (HTTP " + response.code() + ")");
            }
            JsonObject root = gson.fromJson(body.charStream(), JsonObject.class);
            if (root == null || root.has("error"))
            {
                if (root != null && root.get("error").isJsonObject())
                {
                    JsonObject error = root.getAsJsonObject("error");
                    JsonElement code = error.get("code");
                    if (code != null && ("ratelimited".equals(code.getAsString()) || "maxlag".equals(code.getAsString())))
                    {
                        retryAt = retryTime(response.header("Retry-After"), System.currentTimeMillis());
                    }
                    else if (call.request().url().queryParameter("rvparse") != null && error.has("info")
                        && error.get("info").getAsString().contains("rvparse"))
                    {
                        return root;
                    }
                }
                throw new IOException("Wiki API error");
            }
            return root;
        }
    }

    static long retryTime(String value, long now)
    {
        long fallback = now + TimeUnit.MINUTES.toMillis(2);
        if (value == null)
        {
            return fallback;
        }
        if (value.matches("[0-9]{1,10}"))
        {
            return Math.max(fallback, now + TimeUnit.SECONDS.toMillis(Long.parseLong(value)));
        }
        try
        {
            long until = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
            return Math.max(fallback, until);
        }
        catch (DateTimeParseException ex)
        {
            return fallback;
        }
    }
}
