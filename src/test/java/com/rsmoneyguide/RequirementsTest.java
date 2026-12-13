package com.rsmoneyguide;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import org.junit.Test;
import static com.rsmoneyguide.Requirements.Status.*;
import static org.junit.Assert.*;

public class RequirementsTest
{
    private final Map<String, Integer> levels = new HashMap<>();
    private final Map<Quest, QuestState> quests = new EnumMap<>(Quest.class);

    private Requirements.Status status(String rules)
    {
        return new Requirements(rules, "").evaluate(new PlayerSnapshot(false, false, levels, quests), false).status();
    }

    @Test
    public void everyReviewedRuleUsesRealRuneLiteKeys() throws Exception
    {
        for (Skill s : PlayerSnapshot.SKILLS)
        {
            levels.put(s.getName(), 99);
        }
        levels.putAll(Map.of("QP", 350, "Total", 2376, "Free", 1500, "Combat", 126));
        PlayerSnapshot.DIARIES.forEach((name, id) -> levels.put(name, 1));
        for (Quest quest : Quest.values())
        {
            quests.put(quest, QuestState.FINISHED);
        }
        Map<String, GuideRules> rules = GuideRules.load();
        assertEquals(548, rules.size());
        rules.forEach((title, rule) ->
        {
            for (String clause : rule.requirements.rules.split(" "))
            {
                for (String opt : clause.replace("~", "").split("\\|"))
                {
                    if (opt.isEmpty())
                    {
                        continue;
                    }
                    assertEquals(title + " / " + opt, opt.startsWith("!") ? LOCKED : READY, status(opt));
                }
            }
        });
    }

    @Test
    public void membershipAndSkillThreshold()
    {
        Requirements rule = new Requirements("Fishing=40", "");
        levels.put("Fishing", 40);
        assertEquals(LOCKED, rule.evaluate(new PlayerSnapshot(false, false, levels, quests), true).status());
        assertEquals(READY, rule.evaluate(new PlayerSnapshot(true, false, levels, quests), true).status());
        levels.put("Fishing", 39);
        assertEquals(LOCKED, status("Fishing=40"));
        assertEquals(CHECK, status("Fishing=30 ~Fishing=40"));
    }

    @Test
    public void alternativePathsAreNotAddedTogether()
    {
        String lms = "Total=750 Total=1500|QP=30";
        levels.put("Total", 750);
        levels.put("QP", 29);
        assertEquals(LOCKED, status(lms));
        levels.put("QP", 30);
        assertEquals(READY, status(lms));
        levels.put("Total", 1500);
        levels.put("QP", 1);
        assertEquals(READY, status(lms));
    }

    @Test
    public void questsAndUncertainMilestones()
    {
        assertEquals(CHECK, status("REGICIDE"));
        quests.put(Quest.REGICIDE, QuestState.NOT_STARTED);
        assertEquals(READY, status("!REGICIDE"));
        assertEquals(LOCKED, status("+REGICIDE"));
        quests.put(Quest.REGICIDE, QuestState.IN_PROGRESS);
        assertEquals(LOCKED, status("REGICIDE"));
        assertEquals(READY, status("+REGICIDE"));
        assertEquals(CHECK, status("*REGICIDE"));
        quests.put(Quest.REGICIDE, QuestState.FINISHED);
        assertEquals(READY, status("REGICIDE"));
        assertEquals(READY, status("*REGICIDE"));
        assertEquals(LOCKED, status("!REGICIDE"));
    }

    @Test
    public void realGuideChecksDiaryWithQuestAndMagic() throws Exception
    {
        Requirements req = GuideRules.load().get("Casting Tan Leather").requirements;
        levels.put("Magic", 78);
        levels.put("FREMENNIK_HARD", 0);
        quests.put(Quest.LUNAR_DIPLOMACY, QuestState.FINISHED);
        assertEquals(LOCKED, status(req.rules));
        levels.put("FREMENNIK_HARD", 1);
        assertEquals(READY, status(req.rules));
        quests.put(Quest.LUNAR_DIPLOMACY, QuestState.IN_PROGRESS);
        assertEquals(LOCKED, status(req.rules));
    }

    @Test
    public void updateNewQuestAndLevelAndInvalidateEditedPage()
    {
        String content = "{{Mmgtable\n|Skill = {{SCP|Mining|45}}\n|Quest = [[Bone Voyage]]\n|Other = None\n}}";
        GuideRules first = GuideRules.update(null, 321, content, "Mining:45");
        levels.put("Mining", 45);
        quests.put(Quest.BONE_VOYAGE, QuestState.FINISHED);
        assertEquals(READY, status(first.requirements.rules));
        assertTrue(first.requirements.note.isEmpty());
        assertTrue(first.matches(321, "Mining:45"));
        assertFalse(first.matches(321, "Mining:46"));
        assertFalse(first.matches(322, "Mining:45"));
        GuideRules edited = GuideRules.update(first, 322, content.replace("45", "46"), "Mining:46");
        assertEquals(LOCKED, status(edited.requirements.rules));
        GuideRules prose = GuideRules.update(first, 323, content + "\nUpdated guide.", "Mining:45");
        assertSame(first.requirements, prose.requirements);
    }

    @Test
    public void unknownRequirementsNeverSilentlyPass()
    {
        for (String source : new String[]{"#REDIRECT [[Other guide]]",
            "|Skill = None\n|Quest = None\n|Other = " + "x".repeat(16_385) + "\n}}",
            "|Skill = None\n|Quest = [[A New Unknown Quest]]\n|Other = None\n}}",
            "|Skill = None\n|Quest = None\n|Other = Requires a special task\n}}",
            "|Skill = {{SCP|Attack|60}} or {{SCP|Magic|55}}\n|Quest = None\n|Other = None\n}}"})
        {
            Requirements req = GuideRules.update(null, 1, source, "").requirements;
            assertEquals(CHECK, req.evaluate(new PlayerSnapshot(true, false, levels, quests), false).status());
        }
    }

    @Test
    public void questScanIsBoundedAndPublishedOnlyWhenComplete()
    {
        QuestScan scan = new QuestScan();
        Map<Quest, QuestState> result = null;
        for (int i = 0; i < Quest.values().length; i += QuestScan.BUDGET)
        {
            assertNull(result);
            int previous = quests.size();
            result = scan.advance(quest ->
            {
                assertNull(quests.put(quest, QuestState.IN_PROGRESS));
                return QuestState.IN_PROGRESS;
            });
            assertTrue(quests.size() - previous <= 32);
        }
        assertEquals(Quest.values().length, quests.size());
        assertEquals(quests, result);
    }
}
