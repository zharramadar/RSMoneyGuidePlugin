package com.rsmoneyguide;

import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.runelite.api.Client;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.WorldType;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;

/** A client-thread snapshot. No player identity or client references leave the game thread. */
final class PlayerSnapshot
{
    static final Set<Skill> SKILLS = Collections.unmodifiableSet(EnumSet.allOf(Skill.class));

    static final Map<String, Integer> DIARIES = Map.ofEntries(
        Map.entry("ARDOUGNE_MEDIUM", VarbitID.ARDOUGNE_DIARY_MEDIUM_COMPLETE),
        Map.entry("ARDOUGNE_HARD", VarbitID.ARDOUGNE_DIARY_HARD_COMPLETE),
        Map.entry("ARDOUGNE_ELITE", VarbitID.ARDOUGNE_DIARY_ELITE_COMPLETE),
        Map.entry("FALADOR_HARD", VarbitID.FALADOR_DIARY_HARD_COMPLETE),
        Map.entry("FREMENNIK_EASY", VarbitID.FREMENNIK_DIARY_EASY_COMPLETE),
        Map.entry("FREMENNIK_HARD", VarbitID.FREMENNIK_DIARY_HARD_COMPLETE),
        Map.entry("KANDARIN_HARD", VarbitID.KANDARIN_DIARY_HARD_COMPLETE),
        Map.entry("KOUREND_EASY", VarbitID.KOUREND_DIARY_EASY_COMPLETE),
        Map.entry("KOUREND_ELITE", VarbitID.KOUREND_DIARY_ELITE_COMPLETE),
        Map.entry("MORYTANIA_HARD", VarbitID.MORYTANIA_DIARY_HARD_COMPLETE),
        Map.entry("VARROCK_ELITE", VarbitID.VARROCK_DIARY_ELITE_COMPLETE),
        Map.entry("WESTERN_HARD", VarbitID.WESTERN_DIARY_HARD_COMPLETE),
        Map.entry("WILDERNESS_MEDIUM", VarbitID.WILDERNESS_DIARY_MEDIUM_COMPLETE),
        Map.entry("WILDERNESS_HARD", VarbitID.WILDERNESS_DIARY_HARD_COMPLETE),
        Map.entry("WILDERNESS_ELITE", VarbitID.WILDERNESS_DIARY_ELITE_COMPLETE));

    static final Set<Integer> DIARY_IDS = Set.copyOf(DIARIES.values());

    final boolean member;
    final boolean ironman;
    final Map<String, Integer> levels;
    final Map<Quest, QuestState> quests;

    PlayerSnapshot(boolean member, boolean ironman, Map<String, Integer> levels, Map<Quest, QuestState> quests)
    {
        this.member = member;
        this.ironman = ironman;
        this.levels = Map.copyOf(levels);
        this.quests = Map.copyOf(quests);
    }

    static PlayerSnapshot capture(Client client, Map<Quest, QuestState> quests)
    {
        Map<String, Integer> levels = new HashMap<>();
        int free = 0;
        for (Skill skill : SKILLS)
        {
            int level = client.getRealSkillLevel(skill);
            levels.put(skill.getName(), level);
            if (!skill.isMembers())
            {
                free += level;
            }
        }
        levels.put("Free", free);
        levels.put("Total", client.getTotalLevel());
        levels.put("Combat", client.getLocalPlayer().getCombatLevel());
        levels.put("QP", client.getVarpValue(VarPlayerID.QP));
        DIARIES.forEach((name, id) -> levels.put(name, client.getVarbitValue(id)));

        boolean members = client.getWorldType().contains(WorldType.MEMBERS)
            || client.getVarpValue(VarPlayerID.ACCOUNT_CREDIT) > 0;
        return new PlayerSnapshot(members, client.getVarbitValue(VarbitID.IRONMAN) != 0, levels, quests);
    }

    boolean sameAs(PlayerSnapshot previous)
    {
        return previous != null && member == previous.member && ironman == previous.ironman
            && levels.equals(previous.levels) && quests.equals(previous.quests);
    }
}
