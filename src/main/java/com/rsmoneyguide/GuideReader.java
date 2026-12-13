package com.rsmoneyguide;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import net.runelite.client.ui.ColorScheme;
import okhttp3.Call;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import static com.rsmoneyguide.MoneyGuidePanel.area;
import static com.rsmoneyguide.MoneyGuidePanel.scroll;

/** Reader controls run on the EDT. A response belongs only to the request that is still open. */
final class GuideReader extends JPanel
{
    private static final Logger LOG = LoggerFactory.getLogger(GuideReader.class);
    private final WikiClient client;
    private final Executor worker;
    private final JButton reload = new JButton("Reload");
    private final JTextArea title = area();
    private final JTextArea steps = area();
    private final JTextArea setup = area();
    private final JTextArea results = area();
    private final JTabbedPane pages = new JTabbedPane();
    private final Map<WikiMethod, CachedArticle> cache = new LinkedHashMap<>(8, 0.75f, true);
    private WikiMethod method;
    private Call request;

    GuideReader(WikiClient client, Executor worker, Runnable back)
    {
        super(new BorderLayout(0, 6));
        this.client = client;
        this.worker = worker;
        setOpaque(false);

        JButton returnToList = new JButton("Back to list");
        returnToList.addActionListener(event -> back.run());
        reload.addActionListener(event ->
        {
            cache.remove(method);
            load(method);
        });
        JPanel controls = new JPanel(new BorderLayout(5, 0));
        controls.setOpaque(false);
        controls.add(returnToList, BorderLayout.WEST);
        controls.add(reload, BorderLayout.EAST);

        JPanel header = new JPanel(new BorderLayout(0, 5));
        header.setOpaque(false);
        header.add(controls, BorderLayout.NORTH);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 14f));
        title.setForeground(new Color(0xFFCD69));
        title.setBackground(ColorScheme.DARK_GRAY_COLOR);
        title.setBorder(null);
        header.add(title);
        add(header, BorderLayout.NORTH);
        pages.addTab("Guide", scroll(steps));
        pages.addTab("Setup", scroll(setup));
        pages.addTab("Results", scroll(results));
        add(pages);
        JLabel credit = new JLabel("OSRS Wiki contributors · CC BY-NC-SA 3.0", SwingConstants.CENTER);
        credit.setFont(credit.getFont().deriveFont(10f));
        credit.setForeground(new Color(0xB8BDC1));
        add(credit, BorderLayout.SOUTH);
    }

    WikiMethod current()
    {
        return method;
    }

    void load(WikiMethod selected)
    {
        clear();
        method = selected;
        title.setText(method.name);
        pages.setSelectedIndex(0);
        pages.setEnabledAt(1, false);
        pages.setEnabledAt(2, false);
        reload.setEnabled(false);
        CachedArticle cached = cache.get(method);
        if (cached != null && System.nanoTime() - cached.created < TimeUnit.MINUTES.toNanos(5))
        {
            display(cached.article);
            return;
        }
        steps.setText("Loading guide from OSRS Wiki…");
        Call call = client.guideRequest(method);
        request = call;
        worker.execute(() ->
        {
            if (call.isCanceled())
            {
                return;
            }
            try
            {
                WikiArticle article = client.readGuide(call);
                SwingUtilities.invokeLater(() -> complete(call, article));
            }
            catch (IOException | RuntimeException ex)
            {
                if (!call.isCanceled())
                {
                    LOG.debug("Unable to read money making guide", ex);
                    SwingUtilities.invokeLater(() -> complete(call, null));
                }
            }
        });
    }

    private void complete(Call call, WikiArticle article)
    {
        if (request != call)
        {
            return;
        }
        request = null;
        reload.setEnabled(true);
        if (article == null)
        {
            steps.setText(client.retryAt() > System.currentTimeMillis()
                ? "The wiki requested a pause. Please try again later."
                : "Couldn’t load this guide. Use Reload to try again or open the guide on the OSRS Wiki below.");
            return;
        }
        cache.put(method, new CachedArticle(article));
        if (cache.size() > 8)
        {
            cache.remove(cache.keySet().iterator().next());
        }
        display(article);
    }

    void invalidateCache()
    {
        cache.clear();
    }

    private void display(WikiArticle article)
    {
        reload.setEnabled(true);
        steps.setText(article.guide);
        setup.setText(article.setup);
        results.setText(article.results);
        pages.setEnabledAt(1, !article.setup.isEmpty());
        pages.setEnabledAt(2, !article.results.isEmpty());
        steps.setCaretPosition(0);
        setup.setCaretPosition(0);
        results.setCaretPosition(0);
    }

    private static final class CachedArticle
    {
        final long created = System.nanoTime();
        final WikiArticle article;

        CachedArticle(WikiArticle article)
        {
            this.article = article;
        }
    }

    void clear()
    {
        if (request != null)
        {
            request.cancel();
            request = null;
        }
        method = null;
    }

    void focusGuide()
    {
        steps.requestFocusInWindow();
    }
}
