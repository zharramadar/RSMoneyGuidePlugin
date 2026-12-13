package com.rsmoneyguide;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.HttpUrl;
import org.apache.commons.text.StringEscapeUtils;

/** Parses the money-making tables. Remote markup is never rendered in Swing. */
final class WikiMethod
{
    static final String HOST = "oldschool.runescape.wiki";
    static final String PREFIX = "Money making guide/";
    static final String GUIDE = "https://" + HOST + "/w/Money_making_guide";
    // Bound the number of follow-up source requests even if the table is malformed.
    private static final int MAX_METHODS = 2_000;
    private static final Pattern TABLE = Pattern.compile("(?is)<table\\b[^>]*>(.*?)</table>");
    private static final Pattern ROW = Pattern.compile("(?is)<tr\\b[^>]*>(.*?)</tr>");
    private static final Pattern CELL = Pattern.compile("(?is)<td\\b([^>]*)>(.*?)</td>");
    private static final Pattern TITLE = Pattern.compile("\\btitle=\"Money making guide/([^\"]+)\"");
    private static final Pattern PROFIT = Pattern.compile("data-sort-value=\"(-?\\d+(?:\\.\\d+)?)\"");
    private static final Pattern SKILLS = Pattern.compile("data-skill=\"([^\"]+)\"(?: data-level=\"([^\"]+)\")?");
    private static final Pattern TAG = Pattern.compile("<[^>]*>");
    private static final Pattern SPACE = Pattern.compile("\\s+");

    final String name;
    final long profit;
    final String category;
    final String intensity;
    final String interval;
    final boolean members;
    final boolean supplies;
    final String skills;
    Requirements requirements;

    private WikiMethod(List<String> cells, long profit, boolean recurring, boolean supplies) throws IOException
    {
        Matcher title = TITLE.matcher(cells.get(0));
        if (!title.find())
        {
            throw new IOException("Missing guide title");
        }
        name = StringEscapeUtils.unescapeHtml4(title.group(1));
        if (name.isBlank() || name.length() > 250 || name.contains("|") || name.equals(".") || name.equals("..")
            || name.chars().anyMatch(Character::isISOControl))
        {
            throw new IOException("Invalid guide title");
        }
        this.profit = profit;
        this.supplies = supplies;
        category = plain(cells.get(recurring ? 6 : 3));
        intensity = recurring ? "" : plain(cells.get(4));
        interval = recurring ? plain(cells.get(4)) : "";
        if (category.length() > 250 || interval.length() > 250 || intensity.length() > 250)
        {
            throw new IOException("Unexpected wiki field length");
        }
        String access = cells.get(cells.size() - 1);
        members = access.contains("title=\"Members\"") || access.contains("alt=\"Members\"");
        if (!members && !access.contains("alt=\"Free-to-play\"") && !access.contains("title=\"Free-to-play\""))
        {
            throw new IOException("Unknown membership column");
        }
        StringJoiner signature = new StringJoiner(",");
        Matcher tag = SKILLS.matcher(cells.get(recurring ? 5 : 2));
        while (tag.find())
        {
            signature.add(tag.group(1) + ":" +
                (tag.group(2) == null ? "" : StringEscapeUtils.unescapeHtml4(tag.group(2))));
        }
        skills = signature.toString();
        if (skills.length() > 2048)
        {
            throw new IOException("Unexpected wiki skill list length");
        }
    }

    String url()
    {
        return new HttpUrl.Builder().scheme("https").host(HOST).addPathSegments("w/Money_making_guide")
            .addPathSegment(name.replace(' ', '_')).build().uri().toASCIIString();
    }

    boolean recurring()
    {
        return !interval.isEmpty();
    }

    private static String plain(String markup)
    {
        return StringEscapeUtils.unescapeHtml4(SPACE.matcher(TAG.matcher(markup).replaceAll(" "))
            .replaceAll(" ").trim());
    }

    static List<WikiMethod> parse(String html) throws IOException
    {
        List<WikiMethod> methods = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Matcher tables = TABLE.matcher(html);
        while (tables.find())
        {
            Matcher rows = ROW.matcher(tables.group(1));
            if (!rows.find())
            {
                continue;
            }
            String header = plain(rows.group(1));
            boolean recurring = header.equalsIgnoreCase("Method Profit Time Effective profit Recurrence time Skills Category Members");
            boolean supplies = html.lastIndexOf("id=\"Untradeable_supplies\"", tables.start()) >= 0;
            if (!recurring && !header.equalsIgnoreCase("Method Hourly profit Skills Category Intensity Members"))
            {
                continue;
            }
            while (rows.find())
            {
                Matcher cell = CELL.matcher(rows.group(1));
                List<String> cells = new ArrayList<>();
                Long profit = null;
                while (cell.find())
                {
                    if (cells.size() == 1)
                    {
                        Matcher price = PROFIT.matcher(cell.group(1));
                        if (price.find())
                        {
                            profit = Math.round(Double.parseDouble(price.group(1)));
                        }
                        else if (plain(cell.group(2)).matches("-?\\d[\\d,]*"))
                        {
                            profit = Long.parseLong(plain(cell.group(2)).replace(",", ""));
                        }
                    }
                    cells.add(cell.group(2));
                }
                if (profit == null || cells.size() != (recurring ? 8 : 6))
                {
                    throw new IOException("Unrecognized wiki row with " + cells.size()
                        + " cells, profit=" + profit + ", row " + (methods.size() + 1));
                }
                WikiMethod method = new WikiMethod(cells, profit, recurring, supplies);
                if (seen.add(method.name))
                {
                    if (methods.size() >= MAX_METHODS)
                    {
                        throw new IOException("Unexpected number of wiki methods");
                    }
                    methods.add(method);
                }
            }
        }
        if (methods.isEmpty())
        {
            throw new IOException("No wiki rates found");
        }
        methods.sort(Comparator.comparingLong((WikiMethod m) -> m.profit).reversed()
            .thenComparing(m -> m.name, String.CASE_INSENSITIVE_ORDER));
        return methods;
    }
}
