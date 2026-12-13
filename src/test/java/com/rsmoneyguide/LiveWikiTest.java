package com.rsmoneyguide;

import com.google.gson.Gson;
import java.util.List;
import java.util.Map;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.OkHttpClient;
import org.junit.Assume;
import org.junit.Test;
import static org.junit.Assert.*;

public class LiveWikiTest
{
    @Test
    public void readPublicWiki() throws Exception
    {
        Assume.assumeTrue("Set RSMONEY_LIVE=1 to query the real wiki", "1".equals(System.getenv("RSMONEY_LIVE")));
        AtomicInteger requests = new AtomicInteger();
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain ->
        {
            requests.incrementAndGet();
            return chain.proceed(chain.request());
        }).build();
        WikiClient wiki = new WikiClient(client, new Gson());
        try
        {
            List<WikiMethod> methods = wiki.refresh();
            int initial = requests.get();
            System.out.println(initial + " initial feed requests");
            long recurring = methods.stream().filter(WikiMethod::recurring).count();
            long supplies = methods.stream().filter(m -> m.supplies).count();
            Map<String, GuideRules> definitions = GuideRules.load();
            long updated = methods.stream().filter(m -> !definitions.containsKey(m.name)
                || !definitions.get(m.name).requirements.rules.equals(m.requirements.rules)).count();
            System.out.printf("%d hourly, %d recurring, %d supplies, %d with new rules%n",
                methods.size() - recurring - supplies, recurring, supplies, updated);
            assertTrue(recurring > 0);
            assertTrue(methods.size() - recurring > 0);
            long previous = Long.MAX_VALUE;
            for (WikiMethod method : methods)
            {
                assertTrue(method.profit <= previous);
                assertNotNull(method.requirements);
                assertEquals(WikiMethod.HOST, URI.create(method.url()).getHost());
                assertTrue(method.url().startsWith(WikiMethod.GUIDE + "/"));
                previous = method.profit;
            }
            List<WikiMethod> second = wiki.refresh();
            System.out.println((requests.get() - initial) + " repeat feed requests");
            assertFalse(second.isEmpty());
            for (WikiMethod method : second)
            {
                assertNotNull(method.requirements);
            }
            WikiMethod keys = second.stream().filter(m -> m.name.equals("Creating crystal keys"))
                .findFirst().orElseThrow();
            WikiArticle guide = wiki.readGuide(wiki.guideRequest(keys));
            assertTrue(guide.guide.contains("crystal keys"));
            assertTrue(guide.setup.contains("Items"));
            assertTrue(guide.results.contains("Loop half of key"));
            assertTrue(guide.results.contains("Tooth half of key"));
            assertFalse(guide.guide.contains("navbox"));
        }
        finally
        {
            wiki.close();
        }
    }
}
