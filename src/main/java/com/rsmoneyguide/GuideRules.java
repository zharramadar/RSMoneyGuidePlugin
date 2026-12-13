package com.rsmoneyguide;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.runelite.api.Quest;
import net.runelite.api.Skill;

/** Reviewed interpretations are valid only for the matching source fields and skill tags. */
final class GuideRules
{
    private static final Pattern FIELD = Pattern.compile(
        "(?ims)^\\|[ \\t]*(skill|quest|other)[ \\t]*=(.*?)(?=^\\||^\\}\\}|\\z)");
    private static final Pattern LEVEL = Pattern.compile(
        "(?i)\\{\\{SCP\\s*\\|\\s*([a-z ]+?)\\s*\\|\\s*(\\d{1,4})\\+?\\s*}}");
    private static final Pattern QUEST = Pattern.compile(
        "(?i)(?:(started|start|partial completion of|completion of|completed)\\s+)?\\[\\[([^]|]+)(?:\\|[^]]+)?]]");
    private static final Pattern BREAK = Pattern.compile("(?i)<br\\s*/?>|\\n|;");
    private static final Map<String, String> LEVELS = new HashMap<>();
    private static final Map<String, Quest> QUESTS = new HashMap<>();

    static
    {
        for (Skill skill : PlayerSnapshot.SKILLS)
        {
            LEVELS.put(key(skill.getName()), skill.getName());
        }
        LEVELS.put("combatlevel", "Combat");
        LEVELS.put("questpoints", "QP");
        LEVELS.put("totallevel", "Total");
        LEVELS.put("runecrafting", "Runecraft");
        for (Quest quest : Quest.values())
        {
            QUESTS.put(key(quest.getName()), quest);
        }
    }

    private final long revision;
    private final String fieldsHash;
    private final String skillsHash;
    final Requirements requirements;

    private GuideRules(long revision, String fieldsHash, String skillsHash, Requirements requirements)
    {
        this.revision = revision;
        this.fieldsHash = fieldsHash;
        this.skillsHash = skillsHash;
        this.requirements = requirements;
    }

    boolean matches(long current, String skills)
    {
        return revision == current && skillsHash.equals(hash(skills));
    }

    static Map<String, GuideRules> load() throws IOException
    {
        Map<String, GuideRules> rules = new HashMap<>();
        try (InputStream in = GuideRules.class.getResourceAsStream("reviewed.tsv"))
        {
            if (in == null)
            {
                throw new IOException("Missing requirement definitions");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null)
            {
                if (!line.startsWith("#"))
                {
                    String[] row = line.split("\t");
                    Requirements req = new Requirements(row[4].equals("-") ? "" : row[4],
                        row[5].equals("-") ? "" : row[5]);
                    rules.put(row[0], new GuideRules(Long.parseLong(row[1]), row[2], row[3], req));
                }
            }
        }
        return rules;
    }

    static GuideRules update(GuideRules old, long revision, String source, String skills)
    {
        Map<String, String> fields = new HashMap<>();
        Matcher match = FIELD.matcher(source);
        while (match.find())
        {
            fields.putIfAbsent(match.group(1).toLowerCase(Locale.ENGLISH), match.group(2).trim());
        }
        String skill = fields.getOrDefault("skill", "");
        String quest = fields.getOrDefault("quest", "");
        String other = fields.getOrDefault("other", "");
        String fingerprint = hash(skill + "\n" + quest + "\n" + other);
        String signature = hash(skills);
        Requirements req = old != null && fingerprint.equals(old.fieldsHash) && signature.equals(old.skillsHash)
            ? old.requirements : interpret(skill, quest, other, skills);
        return new GuideRules(revision, fingerprint, signature, req);
    }

    // Only accept unambiguous template clauses. Unparsed conditions always require review.
    private static Requirements interpret(String skill, String quest, String other, String skills)
    {
        if (skill.length() + quest.length() + other.length() > 16_384)
        {
            return new Requirements("", "Unusually large requirement fields. Verify the guide on the wiki.");
        }
        List<String> rules = new ArrayList<>();
        List<String> review = new ArrayList<>();
        List<String> tags = new ArrayList<>();
        if (skill.isBlank())
        {
            review.add("skills");
        }
        for (String part : BREAK.split(skill))
        {
            String line = clean(part);
            if (line.isEmpty() || line.equalsIgnoreCase("none"))
            {
                continue;
            }
            boolean recommended = line.toLowerCase(Locale.ENGLISH).matches(".*\\b(recommended|optional)\\b.*");
            String remainder = LEVEL.matcher(line).replaceAll("")
                .replaceAll("(?i)\\b(and|recommended|strongly|highly|required|optional)\\b|[\\s,*()+.]", "");
            if (!remainder.isEmpty())
            {
                review.add("skill conditions");
                continue;
            }
            Matcher levels = LEVEL.matcher(line);
            while (levels.find())
            {
                String name = LEVELS.get(key(levels.group(1)));
                if (name == null)
                {
                    review.add(levels.group(1));
                    continue;
                }
                tags.add(name + "=" + levels.group(2));
                rules.add((recommended ? "~" : "") + name + "=" + levels.group(2));
            }
        }
        String listed = skills.replace("Combat level:", "Combat:").replace("Quest points:", "QP:")
            .replace("Total level:", "Total:").replace(":", "=").replace("+", "");
        if (!listed.equals(String.join(",", tags)))
        {
            review.add("wiki skill list");
        }
        if (quest.isBlank())
        {
            review.add("quest access");
        }
        for (String part : BREAK.split(quest))
        {
            String line = clean(part);
            if (line.isEmpty() || line.equalsIgnoreCase("none"))
            {
                continue;
            }
            boolean optional = line.toLowerCase(Locale.ENGLISH).matches(".*\\b(recommended|optional)\\b.*");
            String remainder = QUEST.matcher(line).replaceAll("")
                .replaceAll("(?i)\\b(and|recommended|optional|required)\\b|[\\s,*().]", "");
            if (!remainder.isEmpty())
            {
                review.add("quest conditions");
                continue;
            }
            Matcher quests = QUEST.matcher(line);
            while (quests.find())
            {
                Quest q = QUESTS.get(key(quests.group(2)));
                if (q == null)
                {
                    review.add(quests.group(2));
                    continue;
                }
                String state = quests.group(1) == null ? "" : quests.group(1).toLowerCase(Locale.ENGLISH);
                String prefix = state.startsWith("start") ? "+" : state.startsWith("partial") ? "*" : "";
                rules.add((optional ? "~" : "") + prefix + q.name());
            }
        }
        if (!clean(other).equalsIgnoreCase("none"))
        {
            review.add("other unlocks");
        }
        String note = review.isEmpty() ? "" : "Check " + String.join(", ", review) + " on the wiki.";
        return new Requirements(String.join(" ", rules), note);
    }

    private static String clean(String line)
    {
        return line.replaceAll("(?i)\\{\\{scp\\|quest}}|^\\s*\\*+|\\.$", "").trim();
    }

    private static String key(String text)
    {
        return text.toLowerCase(Locale.ENGLISH).replaceAll("[^a-z0-9]", "");
    }

    private static String hash(String value)
    {
        try
        {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(24);
            for (int i = 0; i < 12; i++)
            {
                hex.append(Integer.toHexString((bytes[i] & 255) | 256).substring(1));
            }
            return hex.toString();
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new IllegalStateException(e);
        }
    }
}
