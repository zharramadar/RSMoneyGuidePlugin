package com.rsmoneyguide;

import com.google.gson.Gson;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;
import static org.junit.Assert.*;

public class WikiFeedTest
{
    private final Queue<Runnable> work = new ArrayDeque<>();
    private final AtomicLong now = new AtomicLong(1_000_000);
    private final List<List<WikiMethod>> updates = new ArrayList<>();
    private final AtomicInteger requests = new AtomicInteger();

    private WikiFeed feed()
    {
        Gson gson = new Gson();
        OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain ->
        {
            assertFalse(SwingUtilities.isEventDispatchThread());
            int n = requests.incrementAndGet();
            String json;
            if (n == 1)
            {
                String table = WikiTest.HOURLY + WikiTest.row("Extra", "120") + "</table>" + WikiTest.RECURRING;
                json = WikiTest.combined(table, List.of(WikiTest.edit(10, "Farming", 9)));
            }
            else if (n == 2)
            {
                json = gson.toJson(Map.of("query", Map.of("pages", List.of(
                    Map.of("title", WikiMethod.PREFIX + "Extra", "lastrevid", 1),
                    Map.of("title", WikiMethod.PREFIX + "Harvest", "lastrevid", 2)))));
            }
            else if (n == 3)
            {
                json = gson.toJson(Map.of("query", Map.of("pages", List.of(
                    WikiTest.page("Extra", 1, "{{SCP|Mining|45+}}"), WikiTest.page("Harvest", 2, "None")))));
            }
            else
            {
                json = "{\"error\":{\"code\":\"unexpected\"}}";
            }
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(ResponseBody.create(null, json)).build();
        }).build();
        return new WikiFeed(new WikiClient(http, gson), work::add, updates::add, () -> {}, now::get);
    }

    @Test
    public void consentAndDisableCancelQueuedWork() throws Exception
    {
        WikiFeed feed = feed();
        SwingUtilities.invokeAndWait(() ->
        {
            feed.activate();
            feed.refresh();
            assertTrue(work.isEmpty());
            feed.setEnabled(true);
            feed.refresh();
            assertEquals(1, work.size());
            feed.setEnabled(false);
        });
        work.remove().run();
        SwingUtilities.invokeAndWait(() ->
        {
            assertEquals(0, requests.get());
            assertTrue(updates.isEmpty());
            assertFalse(feed.failed());
            feed.close();
        });
    }

    @Test
    public void disablingDuringResponseCancelsTheCallAndStopsPagination() throws Exception
    {
        AtomicReference<WikiFeed> current = new AtomicReference<>();
        AtomicReference<Call> call = new AtomicReference<>();
        OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain ->
        {
            requests.incrementAndGet();
            call.set(chain.call());
            try
            {
                SwingUtilities.invokeAndWait(() -> current.get().setEnabled(false));
            }
            catch (Exception e)
            {
                throw new AssertionError(e);
            }
            String table = WikiTest.HOURLY + WikiTest.row("Extra", "120") + "</table>" + WikiTest.RECURRING;
            String json = WikiTest.combined(table, List.of(WikiTest.edit(10, "Farming", 9)));
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(ResponseBody.create(null, json)).build();
        }).build();
        WikiFeed feed = new WikiFeed(new WikiClient(http, new Gson()), work::add, updates::add, () -> {});
        current.set(feed);
        SwingUtilities.invokeAndWait(() ->
        {
            feed.setEnabled(true);
            feed.activate();
        });
        work.remove().run();
        SwingUtilities.invokeAndWait(() ->
        {
            assertTrue(call.get().isCanceled());
            assertEquals(1, requests.get());
            assertTrue(updates.isEmpty());
            assertFalse(feed.failed());
            feed.close();
        });
    }

    @Test
    public void respectsVisibilityCooldownExpiryAndBackoff() throws Exception
    {
        WikiFeed feed = feed();
        try
        {
            SwingUtilities.invokeAndWait(() ->
            {
                feed.setEnabled(true);
                assertTrue(work.isEmpty());
                feed.activate();
                feed.activate();
                assertEquals(1, work.size());
            });
            work.remove().run();
            SwingUtilities.invokeAndWait(() ->
            {
                assertEquals(1, updates.size());
                assertFalse(feed.available());
                feed.deactivate();
                now.addAndGet(60_000);
                feed.activate();
                assertTrue(feed.available());
                assertTrue(work.isEmpty());
                feed.deactivate();
                now.addAndGet(14 * 60_000);
                feed.refresh();
                assertTrue(work.isEmpty());
                feed.activate();
                assertEquals(1, work.size());
            });
            work.remove().run();
            SwingUtilities.invokeAndWait(() ->
            {
                assertTrue(feed.failed());
                assertTrue(feed.status().startsWith("Stale"));
                assertEquals(1, updates.size());
                feed.deactivate();
                now.addAndGet(119_000);
                feed.activate();
                assertTrue(work.isEmpty());
                now.addAndGet(1_000);
                feed.activate();
                assertEquals(1, work.size());
            });
            work.remove().run();
            SwingUtilities.invokeAndWait(() ->
            {
                now.addAndGet(239_000);
                feed.activate();
                assertTrue(work.isEmpty());
                now.addAndGet(1_000);
                feed.activate();
                assertEquals(1, work.size());
            });
        }
        finally
        {
            SwingUtilities.invokeAndWait(feed::close);
        }
    }
}
