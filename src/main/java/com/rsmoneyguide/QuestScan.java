package com.rsmoneyguide;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;

/** Game thread only. Never expose a partial quest map to the eligibility checks. */
final class QuestScan
{
    static final int BUDGET = 32;
    private static final Quest[] QUESTS = Quest.values();
    private final Map<Quest, QuestState> states = new EnumMap<>(Quest.class);
    private int cursor;

    Map<Quest, QuestState> advance(Function<Quest, QuestState> read)
    {
        int end = Math.min(cursor + BUDGET, QUESTS.length);
        while (cursor < end)
        {
            Quest quest = QUESTS[cursor++];
            states.put(quest, read.apply(quest));
        }
        return cursor == QUESTS.length ? states : null;
    }
}
