package com.rsmoneyguide;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;

final class Requirements
{
    enum Status
    {
        READY("Ready"), CHECK("Check"), LOCKED("Locked");
        final String label;
        Status(String label)
        {
            this.label = label;
        }
    }

    static final class Result
    {
        final List<String> missing = new ArrayList<>();
        final List<String> check = new ArrayList<>();
        final List<String> met = new ArrayList<>();

        Status status()
        {
            return !missing.isEmpty() ? Status.LOCKED : check.isEmpty() ? Status.READY : Status.CHECK;
        }
    }

    final String rules;
    final String note;

    Requirements(String rules, String note)
    {
        this.rules = rules;
        this.note = note;
    }

    // Space-separated clauses are all required. A pipe means alternatives within a clause.
    Result evaluate(PlayerSnapshot player, boolean members)
    {
        Result result = new Result();
        if (members && !player.member)
        {
            result.missing.add("Membership");
        }
        if (!note.isEmpty())
        {
            result.check.add(note);
        }
        if (rules.isBlank())
        {
            return result;
        }

        for (String clause : rules.split(" "))
        {
            boolean recommended = clause.startsWith("~");
            String options = recommended ? clause.substring(1) : clause;
            List<String> labels = new ArrayList<>();
            boolean passed = false;
            boolean unknown = false;
            for (String option : options.split("\\|"))
            {
                Status status = evaluateOption(option, player, labels);
                passed |= status == Status.READY;
                unknown |= status == Status.CHECK;
            }
            String description = String.join(" or ", labels);
            if (passed)
            {
                result.met.add(description);
            }
            else if (recommended || unknown)
            {
                result.check.add((recommended ? "Suggested " : "Verify ") + description);
            }
            else
            {
                result.missing.add(description);
            }
        }
        return result;
    }

    private static Status evaluateOption(String option, PlayerSnapshot player, List<String> labels)
    {
        int equals = option.indexOf('=');
        if (equals > 0 || PlayerSnapshot.DIARIES.containsKey(option))
        {
            String key = equals > 0 ? option.substring(0, equals) : option;
            int target = equals > 0 ? Integer.parseInt(option.substring(equals + 1)) : 1;
            Integer actual = player.levels.get(key);
            String text = equals > 0 ? (key.equals("Free") ? "F2P total" : key) + " " + target
                : option.replace('_', ' ').toLowerCase(Locale.ENGLISH) + " diary";
            if (actual == null)
            {
                labels.add(text + " (unknown)");
                return Status.CHECK;
            }
            labels.add(equals > 0 && actual < target ? text + " (have " + actual + ")" : text);
            return actual >= target ? Status.READY : Status.LOCKED;
        }

        char mode = option.charAt(0);
        Quest quest;
        try
        {
            quest = Quest.valueOf("+*!".indexOf(mode) >= 0 ? option.substring(1) : option);
        }
        catch (IllegalArgumentException ex)
        {
            labels.add(option);
            return Status.CHECK;
        }
        QuestState state = player.quests.get(quest);
        String prefix = mode == '+' ? "Start " : mode == '*' ? "Progress in " : mode == '!' ? "Before " : "Finish ";
        labels.add(prefix + quest.getName());
        if (state == null || ((mode == '*' || mode == '!') && state == QuestState.IN_PROGRESS))
        {
            return Status.CHECK;
        }
        boolean matches = mode == '!' ? state == QuestState.NOT_STARTED
            : mode == '+' ? state != QuestState.NOT_STARTED : state == QuestState.FINISHED;
        return matches ? Status.READY : Status.LOCKED;
    }
}
