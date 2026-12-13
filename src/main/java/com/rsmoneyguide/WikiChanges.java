package com.rsmoneyguide;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A bounded window of public, newest-first MediaWiki changes. No user names or comments. */
final class WikiChanges
{
    static final int LIMIT = 200;
    private final List<Long> ids = new ArrayList<>();
    private final Map<String, Long> revisions = new HashMap<>();
    private final Instant timestamp;
    private int firstLog = Integer.MAX_VALUE;

    private WikiChanges(Instant timestamp)
    {
        this.timestamp = timestamp;
    }

    // Missing or ambiguous change data means the caller must verify the full revision index.
    static WikiChanges read(JsonObject root)
    {
        JsonObject query = root.getAsJsonObject("query");
        if (query == null || !query.has("recentchanges") || !query.get("recentchanges").isJsonArray()
            || !root.has("curtimestamp") || !root.get("curtimestamp").isJsonPrimitive())
        {
            return null;
        }
        try
        {
            if (query.getAsJsonArray("recentchanges").size() > LIMIT)
            {
                return null;
            }
            WikiChanges changes = new WikiChanges(Instant.parse(root.get("curtimestamp").getAsString()));
            for (JsonElement entry : query.getAsJsonArray("recentchanges"))
            {
                if (!entry.isJsonObject() || !changes.add(entry.getAsJsonObject()))
                {
                    return null;
                }
            }
            return changes.ids.isEmpty() ? null : changes;
        }
        catch (DateTimeParseException | NumberFormatException | UnsupportedOperationException | IllegalStateException e)
        {
            return null;
        }
    }

    private boolean add(JsonObject change)
    {
        if (!change.has("rcid") || !change.has("type") || !change.has("title") || change.has("suppressed"))
        {
            return false;
        }
        long id = change.get("rcid").getAsLong();
        String type = change.get("type").getAsString();
        String title = change.get("title").getAsString();
        if (id <= 0 || title.isBlank() || ids.contains(id))
        {
            return false;
        }
        if ("log".equals(type))
        {
            // Moves, deletions and restorations can affect both source and destination titles.
            firstLog = Math.min(firstLog, ids.size());
        }
        else if (!"edit".equals(type) && !"new".equals(type))
        {
            return false;
        }
        else if (title.startsWith(WikiMethod.PREFIX))
        {
            if (!change.has("revid") || change.get("revid").getAsLong() <= 0)
            {
                return false;
            }
            revisions.merge(title.substring(WikiMethod.PREFIX.length()), change.get("revid").getAsLong(), Math::max);
        }
        ids.add(id);
        return true;
    }

    boolean covers(WikiChanges previous)
    {
        if (previous == null || timestamp.isBefore(previous.timestamp) || ids.size() < previous.ids.size())
        {
            return false;
        }
        // Never infer coverage from consecutive rcids. Other namespaces share that counter.
        int overlap = ids.indexOf(previous.ids.get(0));
        if (overlap < 0 || firstLog < overlap)
        {
            return false;
        }
        int length = Math.min(ids.size() - overlap, previous.ids.size());
        return ids.subList(overlap, overlap + length).equals(previous.ids.subList(0, length));
    }

    long latest(String name)
    {
        return revisions.getOrDefault(name, -1L);
    }
}
