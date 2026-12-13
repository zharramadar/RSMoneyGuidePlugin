package com.rsmoneyguide;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;
import static com.rsmoneyguide.WikiTest.*;
import static org.junit.Assert.*;

public class WikiChangesTest
{
    private static final Gson GSON = new Gson();
    private static final String TITLE = WikiMethod.PREFIX + "Mining ore";
    private static final String TABLE = HOURLY + row("Mining ore", "300") + "</table>" + RECURRING;
    private static final Map<String, Object> OTHER = edit(42, "Draynor Village", 1);
    private final Queue<String> responses = new ArrayDeque<>();
    private final Queue<String> requests = new ArrayDeque<>();

    private static WikiChanges changes(List<?> edits)
    {
        return WikiChanges.read(GSON.fromJson(combined(TABLE, edits), JsonObject.class));
    }

    @Test
    public void requiresContinuousHistoryAndHandlesMovesAndMissingData()
    {
        Map<String, Object> older = edit(20, "Rock", 2);
        WikiChanges before = changes(List.of(OTHER, older));
        assertFalse(before.covers(null));
        assertTrue(before.covers(before));
        assertTrue(changes(List.of(edit(61, TITLE, 30), OTHER)).covers(before));
        assertFalse(changes(List.of(OTHER)).covers(before));
        assertFalse(changes(List.of(edit(62, TITLE, 31), older)).covers(before));
        assertFalse(changes(List.of(OTHER, edit(40, TITLE, 3))).covers(before));
        assertFalse(changes(List.of(Map.of("rcid", 64, "title", "Move", "type", "log"), OTHER)).covers(before));
        assertNull(changes(List.of()));
        assertNull(changes(List.of(OTHER, OTHER)));
        assertNull(changes(List.of(Map.of("rcid", 43, "type", "edit", "title", TITLE))));
        assertNull(changes(List.of(Map.of("rcid", 44, "type", "edit", "suppressed", true))));
    }

    private WikiClient client()
    {
        OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain ->
        {
            HttpUrl url = chain.request().url();
            String kind = url.queryParameter("rvparse") != null ? "combined"
                : "parse".equals(url.queryParameter("action")) ? "table" : url.queryParameter("prop");
            assertEquals(requests.remove(), kind);
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(ResponseBody.create(null, responses.remove())).build();
        }).build();
        return new WikiClient(http, GSON);
    }

    private void expect(String kind, String body)
    {
        requests.add(kind);
        responses.add(body);
    }

    private void index(int revision)
    {
        expect("info", GSON.toJson(Map.of("query", Map.of("pages", List.of(
            Map.of("title", TITLE, "lastrevid", revision),
            Map.of("title", WikiMethod.PREFIX + "Harvest", "lastrevid", 2))))));
    }

    private void sources(int revision, String quest)
    {
        expect("revisions", GSON.toJson(Map.of("query", Map.of("pages", List.of(
            page("Mining ore", revision, "{{SCP|Mining|45+}}"), page("Harvest", 2, "None")))))
            .replace("Bone Voyage", quest));
    }

    private void initial()
    {
        expect("combined", combined(TABLE, List.of(OTHER)));
        index(1);
        sources(1, "Bone Voyage");
    }

    @Test
    public void oneRequestWhenUnchangedAndDetectsQuestEditWithIdenticalRatesAndSkills() throws Exception
    {
        WikiClient wiki = client();
        initial();
        WikiMethod original = wiki.refresh().get(0);
        assertEquals("Mining=45 BONE_VOYAGE", original.requirements.rules);
        expect("combined", combined(TABLE, List.of(OTHER)));
        assertSame(original.requirements, wiki.refresh().get(0).requirements);
        Map<String, Object> unrelated = edit(65, "Falador", 8);
        expect("combined", combined(TABLE, List.of(unrelated, OTHER)));
        assertSame(original.requirements, wiki.refresh().get(0).requirements);
        expect("combined", combined(TABLE, List.of(edit(70, TITLE, 9), unrelated, OTHER)));
        sources(9, "Regicide");
        WikiMethod changed = wiki.refresh().get(0);
        assertEquals(original.profit, changed.profit);
        assertEquals("Mining=45 REGICIDE", changed.requirements.rules);
        assertTrue(requests.isEmpty());
    }

    @Test
    public void failedRefreshDoesNotAdvanceHistoryAndLostOverlapChecksAllRevisions() throws Exception
    {
        WikiClient wiki = client();
        initial();
        wiki.refresh();
        Map<String, Object> guide = edit(80, TITLE, 8);
        expect("combined", combined(TABLE, List.of(guide, OTHER)));
        expect("revisions", "{\"error\":{\"code\":\"temporary\"}}");
        try
        {
            wiki.refresh();
            fail("Expected a source error");
        }
        catch (IOException expected)
        {
            assertTrue(requests.isEmpty());
        }
        // Overlaps only the failed request. We have to fall back to the revision index.
        expect("combined", combined(TABLE, List.of(edit(120, "Bank", 44), guide)));
        index(9);
        sources(9, "Regicide");
        assertEquals("Mining=45 REGICIDE", wiki.refresh().get(0).requirements.rules);
        assertTrue(requests.isEmpty());
    }

    @Test
    public void newRowsAndChangedSkillTagsAreCheckedEvenWithoutAnEditNotification() throws Exception
    {
        WikiClient wiki = client();
        initial();
        wiki.refresh();
        String expanded = HOURLY + row("Additional ore", "900")
            + row("Mining ore", "300").replace("45+", "55+") + "</table>" + RECURRING;
        expect("combined", combined(expanded, List.of(OTHER)));
        expect("revisions", GSON.toJson(Map.of("query", Map.of("pages", List.of(
            page("Mining ore", 1, "{{SCP|Mining|55+}}"), page("Additional ore", 100, "{{SCP|Mining|45+}}"))))));
        List<WikiMethod> updated = wiki.refresh();
        assertEquals("Additional ore", updated.get(0).name);
        assertEquals("Mining=45 BONE_VOYAGE", updated.get(0).requirements.rules);
        assertEquals("Mining=55 BONE_VOYAGE", updated.get(1).requirements.rules);
        assertTrue(requests.isEmpty());
    }

    @Test
    public void fallsBackToRegularParserIfRenderedRevisionsDisappear() throws Exception
    {
        WikiClient wiki = client();
        expect("combined", combined("{{MMG list}}", List.of(OTHER)));
        String table = GSON.toJson(Map.of("parse", Map.of("text", TABLE)));
        expect("table", table);
        index(1);
        sources(1, "Bone Voyage");
        wiki.refresh();
        // Don't keep probing a removed feature on each subsequent refresh.
        expect("table", table);
        index(3);
        sources(3, "Regicide");
        assertEquals("Mining=45 REGICIDE", wiki.refresh().get(0).requirements.rules);
        assertTrue(requests.isEmpty());
    }
}
