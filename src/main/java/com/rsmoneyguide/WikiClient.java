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
    private static final long MAX_BYTES = 8L * 1024 * 1024;
    private final RateLimiter limiter = RateLimiter.create(1.0);
    private final OkHttpClient http;
    private final Gson gson;
    private final Map<String, GuideRules> cache = new HashMap<>();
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
            if (cache.isEmpty())
            {
                cache.putAll(GuideRules.load());
            }

            JsonObject page = get(HttpUrl.get(API + "?action=parse&page=Money_making_guide&prop=text&format=json&formatversion=2"));
            List<WikiMethod> methods = WikiMethod.parse(page.getAsJsonObject("parse").get("text").getAsString());
            if (methods.stream().noneMatch(WikiMethod::recurring)
                || methods.stream().noneMatch(m -> !m.recurring() && !m.supplies))
            {
                throw new IOException("Missing wiki table");
            }
            Map<String, Long> revisions = revisions(methods);
            List<WikiMethod> changed = new ArrayList<>();
            for (WikiMethod method : methods)
            {
                GuideRules known = cache.get(method.name);
                if (known != null && known.matches(revisions.getOrDefault(method.name, -1L), method.skills))
                {
                    method.requirements = known.requirements;
                }
                else
                {
                    changed.add(method);
                }
            }
            for (int i = 0; i < changed.size(); i += 40)
            {
                update(changed.subList(i, Math.min(changed.size(), i + 40)), revisions);
            }
            cache.keySet().retainAll(methods.stream().map(m -> m.name).collect(Collectors.toSet()));
            return methods;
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

        private void update(List<WikiMethod> changed, Map<String, Long> revisions) throws IOException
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
                cache.put(method.name, rules);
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
            .header("User-Agent", "MoneyGuide/1.0.1 (RuneLite plugin; https://github.com/zharramadar/RSMoneyGuidePlugin)")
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
                    JsonElement code = root.getAsJsonObject("error").get("code");
                    if (code != null && ("ratelimited".equals(code.getAsString()) || "maxlag".equals(code.getAsString())))
                    {
                        retryAt = retryTime(response.header("Retry-After"), System.currentTimeMillis());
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
