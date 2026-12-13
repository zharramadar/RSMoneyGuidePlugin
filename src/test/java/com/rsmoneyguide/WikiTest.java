package com.rsmoneyguide;

import com.google.gson.Gson;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;
import static org.junit.Assert.*;

public class WikiTest
{
    static final String HOURLY = "<table><tr><th>Method</th><th>Hourly profit</th><th>Skills</th>"
        + "<th>Category</th><th>Intensity</th><th>Members</th></tr>";
    static final String RECURRING = "<table><tr><th>Method</th><th>Profit</th><th>Time</th>"
        + "<th>Effective<br/>profit</th><th>Recurrence<br/>time</th><th>Skills</th><th>Category</th><th>Members</th></tr>"
        + "<tr><td><a title=\"Money making guide/Harvest\">A</a></td><td data-sort-value=\"100\">100</td>"
        + "<td>00:05:00</td><td data-sort-value=\"1200\">1,200</td><td>04:00:00</td>"
        + "<td>None</td><td>Farming</td><td><img alt=\"Members\"></td></tr></table>";

    static String row(String title, String profit)
    {
        return "<tr><td><a href=\"https://untrusted.invalid\" title=\"Money making guide/" + title
            + "\">name</a></td><td data-sort-value=\"" + profit + "\">rounded</td>"
            + "<td><span data-skill=\"Mining\" data-level=\"45+\">45+</span></td><td>Skilling/Mining</td>"
            + "<td>Low</td><td><img alt=\"Free-to-play\"></td></tr>";
    }

    @Test
    public void numericRankingAndSafeLinks() throws Exception
    {
        List<WikiMethod> list = WikiMethod.parse(HOURLY + row("Ore", "99.8") + row("A &amp; B", "1000")
            + row("Loss", "-150") + row("Ore", "99.8") + "</table>" + RECURRING);
        assertEquals(4, list.size());
        assertEquals("A & B", list.get(0).name);
        assertTrue(list.get(0).url().startsWith(WikiMethod.GUIDE + "/A_"));
        assertFalse(list.get(0).members);
        assertEquals("Mining:45+", list.get(0).skills);
        assertEquals(100L, list.get(1).profit);
        assertEquals("04:00:00", list.get(1).interval);
        assertTrue(list.get(1).recurring());
        assertTrue(list.get(1).members);
        assertEquals(-150L, list.get(3).profit);
    }

    @Test
    public void suppliesUseTheDisplayedProfit()
        throws Exception
    {
        WikiMethod method = WikiMethod.parse("<h3 id=\"Untradeable_supplies\"></h3>" + HOURLY
            + row("Special", "0").replace(" data-sort-value=\"0\">rounded", "><span>1,234,500</span>")
            + "</table>").get(0);
        assertTrue(method.supplies);
        assertEquals(1234500L, method.profit);
    }

    @Test(expected = IOException.class)
    public void rejectsMissingTable() throws Exception
    {
        WikiMethod.parse("<html>Temporary outage</html>");
    }

    @Test(expected = IOException.class)
    public void rejectsUnknownMembership() throws Exception
    {
        WikiMethod.parse(HOURLY + row("New", "1").replace("Free-to-play", "Unknown") + "</table>");
    }

    static Map<String, Object> edit(long id, String title, long revision)
    {
        return Map.of("rcid", id, "type", "edit", "title", title, "revid", revision);
    }

    static String combined(String table, List<?> changes)
    {
        return new Gson().toJson(Map.of("curtimestamp", "2026-12-13T04:00:00Z",
            "query", Map.of("recentchanges", changes, "pages", List.of(Map.of(
                "title", "Money making guide", "revisions", List.of(Map.of("content", table, "revid", 10)))))));
    }

    @Test
    public void readsNewGuideAndNewRateThenReusesOnlyUnchangedRules() throws Exception
    {
        Gson gson = new Gson();
        AtomicInteger updates = new AtomicInteger();
        AtomicInteger parses = new AtomicInteger();
        AtomicInteger requests = new AtomicInteger();
        OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain ->
        {
            requests.incrementAndGet();
            Request req = chain.request();
            assertEquals(WikiMethod.HOST, req.url().host());
            assertEquals("/api.php", req.url().encodedPath());
            assertEquals("GET", req.method());
            assertNull(req.body());
            assertTrue(req.url().isHttps());
            assertTrue(req.header("User-Agent").startsWith("MoneyGuide/"));
            assertTrue(req.header("User-Agent").contains("https://github.com/zharramadar/RSMoneyGuidePlugin"));
            assertNull(req.header("Cache-Control"));
            assertEquals("60", req.url().queryParameter("maxage"));
            assertEquals("60", req.url().queryParameter("smaxage"));
            String json;
            if ("recentchanges".equals(req.url().queryParameter("list")))
            {
                int pass = parses.incrementAndGet();
                String current = row("New guide", "" + pass);
                String page = HOURLY + (pass < 3 ? current + row("Withdrawn", "0") : current.replace("45+", "65+"))
                    + "</table>" + RECURRING;
                assertEquals("1", req.url().queryParameter("rvparse"));
                Map<String, Object> unrelated = edit(100, "Woodcutting", 72);
                Map<String, Object> revised = edit(102, WikiMethod.PREFIX + "New guide", 4);
                Map<String, Object> newer = edit(103, WikiMethod.PREFIX + "New guide", 5);
                json = combined(page, pass <= 2 ? List.of(unrelated)
                    : pass == 3 ? List.of(revised, unrelated) : List.of(newer, revised, unrelated));
            }
            else if ("info".equals(req.url().queryParameter("prop")))
            {
                assertEquals(1, parses.get());
                assertNull("All relevant revisions found on first page", req.url().queryParameter("gapcontinue"));
                json = gson.toJson(Map.of("continue", Map.of("gapcontinue", "More", "continue", "gapcontinue||"),
                    "query", Map.of("pages", List.of(
                    Map.of("title", WikiMethod.PREFIX + "New guide", "lastrevid", parses.get() < 3 ? 1 : parses.get() + 1),
                    Map.of("title", WikiMethod.PREFIX + "Withdrawn", "lastrevid", 3),
                    Map.of("title", WikiMethod.PREFIX + "Harvest", "lastrevid", 2)))));
            }
            else
            {
                boolean initial = updates.incrementAndGet() == 1;
                if (!initial)
                {
                    assertEquals(WikiMethod.PREFIX + "New guide", req.url().queryParameter("titles"));
                }
                json = gson.toJson(Map.of("query", Map.of("pages", initial ? List.of(
                    page("New guide", 1, "{{SCP|Mining|45+}}"), page("Withdrawn", 3, "None"),
                    page("Harvest", 2, "None")) : List.of(page("New guide", 4, "{{SCP|Mining|65+}}")))));
            }
            return new Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ResponseBody.create(MediaType.get("application/json"), json)).build();
        }).build();
        WikiClient client = new WikiClient(http, gson);
        WikiMethod first = client.refresh().get(1);
        assertEquals(3, requests.get());
        WikiMethod second = client.refresh().get(1);
        assertEquals("Price-only changes need one call", 4, requests.get());
        assertEquals(1L, first.profit);
        assertEquals(2L, second.profit);
        assertEquals("Mining=45 BONE_VOYAGE", first.requirements.rules);
        assertTrue(first.requirements.note.isEmpty());
        assertSame(first.requirements, second.requirements);
        assertEquals(1, updates.get());
        List<WikiMethod> third = client.refresh();
        assertEquals(2, third.size());
        assertEquals(3L, third.get(1).profit);
        assertEquals("Mining=65 BONE_VOYAGE", third.get(1).requirements.rules);
        assertEquals(2, updates.get());
        assertEquals(6, requests.get());
        // Pass four announces revision five but a stale source response still contains revision four.
        WikiMethod stale = client.refresh().get(1);
        assertEquals("Edit to the guide alone triggers a source fetch", 8, requests.get());
        assertTrue(stale.requirements.rules.isEmpty());
        assertFalse(stale.requirements.note.isEmpty());
        client.close();
    }

    static Map<String, Object> page(String title, long rev, String skill)
    {
        String content = "{{Mmgtable\n|Skill = " + skill + "\n|Quest = [[Bone Voyage]]\n|Other = None\n}}";
        return Map.of("title", WikiMethod.PREFIX + title, "revisions",
            List.of(Map.of("revid", rev, "slots", Map.of("main", Map.of("content", content)))));
    }

    @Test(expected = IOException.class)
    public void rejectsNetworkError() throws Exception
    {
        OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain ->
            new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(503)
                .message("Busy").body(ResponseBody.create(null, "")).build()).build();
        new WikiClient(http, new Gson()).refresh();
    }

    @Test
    public void retryAfterUnderstandsSecondsDatesAndInvalidInput()
    {
        long now = Instant.parse("2026-12-13T00:00:00Z").toEpochMilli();
        assertEquals(now + 600_000, WikiClient.retryTime("600", now));
        assertEquals(now + 900_000, WikiClient.retryTime("Sun, 13 Dec 2026 00:15:00 GMT", now));
        assertEquals(now + 120_000, WikiClient.retryTime("0", now));
        assertEquals(now + 120_000, WikiClient.retryTime("invalid", now));
    }

    @Test
    public void rateLimitPausesBothRefreshAndReader() throws Exception
    {
        AtomicInteger requests = new AtomicInteger();
        OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain ->
        {
            requests.incrementAndGet();
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(429).header("Retry-After", "600").message("Slow down").body(ResponseBody.create(null, "")).build();
        }).build();
        WikiClient wiki = new WikiClient(http, new Gson());
        WikiMethod method = WikiMethod.parse(RECURRING).get(0);
        long before = System.currentTimeMillis();
        try
        {
            wiki.refresh();
            fail("Expected throttling");
        }
        catch (IOException expected)
        {
            assertTrue(wiki.retryAt() >= before + 600_000);
        }
        try
        {
            wiki.readGuide(wiki.guideRequest(method));
            fail("Reader ignored pause");
        }
        catch (IOException expected)
        {
            assertEquals(1, requests.get());
        }
    }

    @Test(expected = IOException.class)
    public void rejectDotSegmentsInWikiTitles() throws Exception
    {
        WikiMethod.parse(HOURLY + row("..", "50") + "</table>");
    }

    @Test(expected = IOException.class)
    public void rejectOversizedGuideText() throws Exception
    {
        WikiArticle.parse("x".repeat(100_001));
    }
}
