package com.rsmoneyguide;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.commons.text.StringEscapeUtils;

/** Text-only view of a rendered Money making guide page. Never execute markup or load inline images. */
final class WikiArticle
{
    private static final Pattern FOOTER = Pattern.compile(
        "(?is)<table\\b[^>]*class=\"navbox\\b|<hr\\s*/?>\\s*<div[^>]*>\\s*<b>Check the live price|<!--\\s*NewPP");
    private static final Pattern SUMMARY = Pattern.compile("(?i)<table\\b[^>]*class=\"wikitable\\b[^>]*>");
    private static final Pattern TABLE = Pattern.compile("(?i)<(/?)table\\b[^>]*>");
    private static final Pattern CELL = Pattern.compile("(?is)<t([hd])\\b[^>]*>(.*?)</t\\1>");
    private static final Pattern RESULTS = Pattern.compile(
        "^(profit|experience|inputs|outputs|effective profit|activity time|minimum recurrence|time taken|revenue|cost)\\b.*");

    final String guide;
    final String setup;
    final String results;

    private WikiArticle(String guide, String setup, String results)
    {
        this.guide = guide;
        this.setup = setup;
        this.results = results;
    }

    static WikiArticle parse(String html) throws IOException
    {
        Matcher footer = FOOTER.matcher(html);
        String page = footer.find() ? html.substring(0, footer.start()) : html;
        StringBuilder setup = new StringBuilder();
        StringBuilder results = new StringBuilder();
        Matcher summary = SUMMARY.matcher(page);
        if (summary.find())
        {
            // The inventory grid can be nested inside the summary. Keep the instructions after its outer </table>.
            int depth = 1;
            Matcher table = TABLE.matcher(page).region(summary.end(), page.length());
            while (table.find())
            {
                depth += table.group(1).isEmpty() ? 1 : -1;
                if (depth == 0)
                {
                    String grid = page.substring(summary.end(), table.start())
                        .replaceAll("(?is)<table\\b[^>]*>.*?</table>", "")
                        .replaceAll("(?is)<td\\b[^>]*\\browspan=[^>]*>.*?</td>", "");
                    if (grid.contains("Requirements") || grid.contains("requirements") || grid.contains("Inputs"))
                    {
                        readSummary(grid, setup, results);
                        page = page.substring(0, summary.start()) + "\n\n" + page.substring(table.end());
                    }
                    break;
                }
            }
        }
        String body = text(page);
        // Bound the amount of third-party text laid out on the Swing thread.
        if (body.length() + setup.length() + results.length() > 100_000)
        {
            throw new IOException("Guide too large for sidebar");
        }
        if (body.isBlank() && setup.length() == 0 && results.length() == 0)
        {
            throw new IOException("No readable wiki content");
        }
        return new WikiArticle(body.isBlank() ? "See Setup and Results for this method." : body,
            setup.toString().strip(), results.toString().strip());
    }

    private static void readSummary(String grid, StringBuilder setup, StringBuilder results)
    {
        // A header row applies to the cells in the following row, often in two columns.
        List<String> headings = new ArrayList<>();
        int lastHeader = -1;
        int column = 0;
        Matcher cells = CELL.matcher(grid);
        while (cells.find())
        {
            String value = text(cells.group(2));
            if (cells.group(1).equalsIgnoreCase("h"))
            {
                if (lastHeader < 0 || grid.substring(lastHeader, cells.start()).contains("</tr>"))
                {
                    headings.clear();
                    column = 0;
                }
                lastHeader = cells.end();
                headings.add(value);
            }
            else
            {
                lastHeader = -1;
                if (column >= headings.size())
                {
                    continue;
                }
                String key = headings.get(column++);
                if (key.isBlank() || value.isBlank() || key.equalsIgnoreCase("Requirements"))
                {
                    continue;
                }
                StringBuilder target = RESULTS.matcher(key.toLowerCase(Locale.ENGLISH)).matches() ? results : setup;
                target.append(key).append('\n').append(value).append("\n\n");
            }
        }
    }

    private static String text(String html)
    {
        String visible = html.replaceAll("(?is)<!--.*?-->|<(script|style|noscript)\\b[^>]*>.*?</\\1>", "")
            .replaceAll("(?is)<span\\b[^>]*class=\"mw-editsection\"[^>]*>.*?</span>\\s*</span>", "")
            .replaceAll("(?i)<span\\b[^>]*data-skill=\"([^\"]+)\"[^>]*>", " $1 ")
            .replaceAll("(?i)<span\\b[^>]*class=\"mmg-itemline[^\"]*\"[^>]*>", "\n")
            .replaceAll("(?i)<li\\b[^>]*>", "\n• ")
            .replaceAll("(?i)<(?:br\\b[^>]*|/tr|/li|/div|/td|/th)>", "\n")
            .replaceAll("(?i)</?(?:p|h[1-6]|ul|ol|dl|table)\\b[^>]*>", "\n\n")
            .replaceAll("<[^>]*>", "");
        return StringEscapeUtils.unescapeHtml4(visible).replace('\u00a0', ' ')
            .replaceAll("[\\t\\r ]+", " ").replaceAll(" +([,.)])", "$1")
            .replaceAll(" *\n *", "\n").replaceAll("\n{3,}", "\n\n")
            .replaceAll("\n\n•", "\n•").strip();
    }
}
