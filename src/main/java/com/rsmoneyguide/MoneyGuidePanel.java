package com.rsmoneyguide;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.util.LinkBrowser;

final class MoneyGuidePanel extends PluginPanel
{
    private static final Color GOLD = new Color(0xFFCD69);
    private static final Color DIM = new Color(0xB8BDC1);
    private static final Color GREEN = new Color(0x7CE5AF);
    private static final Color RED = new Color(0xFF9884);
    private static final Color BG = ColorScheme.DARK_GRAY_COLOR;
    private static final NumberFormat GP = NumberFormat.getIntegerInstance(Locale.ENGLISH);
    private final JLabel account = label("", DIM);
    private final JLabel source = label("", DIM);
    private final JLabel count = label("", DIM);
    private final JButton refresh = new JButton("Refresh");
    private final JButton read = new JButton("Read guide");
    private final JButton open = new JButton("Open wiki guide");
    private final JComboBox<String> view = new JComboBox<>(new String[]{"Hourly", "Recurring", "Supplies", "My stats"});
    private final JComboBox<String> filter = new JComboBox<>(new String[]{"Ready", "Check", "Locked", "All"});
    private final JTextField search = new JTextField();
    private final DefaultListModel<Entry> model = new DefaultListModel<>();
    private final JList<Entry> list = new JList<>(model);
    private final JTextArea details = area();
    private final JTextArea stats = area();
    private final JScrollPane explanation = scroll(details);
    private final JPanel results = new JPanel(new BorderLayout(0, 5));
    private final JPanel body = new JPanel(new BorderLayout());
    private final JScrollPane profile = scroll(stats);
    private final JPanel overview = new JPanel(new BorderLayout(0, 7));
    private final JPanel offline = new JPanel(new BorderLayout(0, 6));
    private final JButton connect = new JButton("Enable live wiki");
    private final List<Entry> entries = new ArrayList<>();
    private final GuideReader reader;
    private final WikiFeed feed;
    private final Runnable rescan;
    private List<WikiMethod> methods = Collections.emptyList();
    private PlayerSnapshot player;
    private boolean wikiEnabled;
    private boolean scanning;
    volatile boolean active;

    MoneyGuidePanel(WikiClient client, Executor worker, Runnable rescan)
    {
        this(client, worker, rescan, LinkBrowser::browse);
    }

    MoneyGuidePanel(WikiClient client, Executor worker, Runnable rescan, Consumer<String> browse)
    {
        super(false);
        this.rescan = rescan;
        reader = new GuideReader(client, worker, this::backToList);
        feed = new WikiFeed(client, worker, this::setMethods, this::updateStatus);
        setLayout(new BorderLayout(0, 7));
        setBackground(BG);
        setBorder(BorderFactory.createEmptyBorder(10, 7, 7, 7));

        JPanel header = new JPanel(new GridLayout(0, 1, 0, 3));
        header.setOpaque(false);
        JLabel title = label("Money Guide", GOLD);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 16f));
        header.add(pair(title, refresh));
        header.add(account);
        JPanel selects = new JPanel(new GridLayout(1, 2, 5, 0));
        selects.setOpaque(false);
        selects.add(view);
        selects.add(filter);
        header.add(selects);
        JButton clear = new JButton("Clear");
        clear.addActionListener(event -> search.setText(""));
        header.add(pair(search, clear));
        header.add(pair(count, source));
        overview.setOpaque(false);
        overview.add(header, BorderLayout.NORTH);

        body.setOpaque(false);
        results.setOpaque(false);
        list.setBackground(BG);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setToolTipText("Double-click a method or press Enter to read its guide");
        list.setCellRenderer(new Row());
        // With only a fixed height, Swing measures every wrapped row on each filter change.
        list.setFixedCellHeight(86);
        list.setFixedCellWidth(160);
        results.add(scroll(list), BorderLayout.CENTER);
        explanation.setPreferredSize(new Dimension(0, 126));
        results.add(explanation, BorderLayout.SOUTH);
        JTextArea privacy = area();
        privacy.setText("Get live rates, requirements and guides from the OSRS Wiki.\n\n"
            + MoneyGuideConfig.WARNING + ".\n\n"
            + "oldschool.runescape.wiki sees the pages requested, including guides you open. "
            + "Your character and searches stay local.\n\n"
            + "You can turn this off in Money Guide settings.");
        privacy.setCaretPosition(0);
        offline.setOpaque(false);
        offline.add(scroll(privacy));
        offline.add(connect, BorderLayout.SOUTH);
        body.add(offline);
        overview.add(body, BorderLayout.CENTER);
        overview.add(read, BorderLayout.SOUTH);
        add(overview, BorderLayout.CENTER);
        add(open, BorderLayout.SOUTH);
        search.setToolTipText("Find a method, category, skill, quest or diary");
        search.putClientProperty("JTextField.placeholderText", "Search guides");
        refresh.setToolTipText("Refresh public wiki data, at most once a minute");
        source.setToolTipText("OSRS Wiki contributors · CC BY-NC-SA 3.0 · Local refresh time");
        filter.setToolTipText("Check includes unmet suggestions and unverified conditions");
        refresh.addActionListener(event ->
        {
            rescan.run();
            feed.refresh();
        });
        view.addActionListener(event ->
        {
            showView();
            search.setText("");
            rebuild();
        });
        filter.addActionListener(event -> rebuild());
        search.getDocument().addDocumentListener(new DocumentListener()
        {
            public void insertUpdate(DocumentEvent e) { rebuild(); }
            public void removeUpdate(DocumentEvent e) { rebuild(); }
            public void changedUpdate(DocumentEvent e) { rebuild(); }
        });
        list.addListSelectionListener(event ->
        {
            if (!event.getValueIsAdjusting())
            {
                showDetails();
            }
        });
        read.addActionListener(event -> readSelected());
        list.addMouseListener(new MouseAdapter()
        {
            @Override
            public void mouseClicked(MouseEvent event)
            {
                if (SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 2)
                {
                    int index = list.locationToIndex(event.getPoint());
                    if (index >= 0 && list.getCellBounds(index, index).contains(event.getPoint()))
                    {
                        list.setSelectedIndex(index);
                        readSelected();
                    }
                }
            }
        });
        list.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "readGuide");
        list.getActionMap().put("readGuide", new AbstractAction()
        {
            @Override public void actionPerformed(ActionEvent event) { readSelected(); }
        });
        reader.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "returnToList");
        reader.getActionMap().put("returnToList", new AbstractAction()
        {
            @Override public void actionPerformed(ActionEvent event) { backToList(); }
        });
        open.addActionListener(event ->
        {
            Entry item = list.getSelectedValue();
            WikiMethod page = reader.current();
            if (page == null && item != null)
            {
                page = item.method;
            }
            browse.accept(page == null ? WikiMethod.GUIDE : page.url());
        });
        showView();
        updateStatus();
        setPlayer(null);
    }

    void configureWiki(boolean enabled, Runnable enable)
    {
        connect.addActionListener(event -> enable.run());
        setWikiEnabled(enabled);
    }

    void setWikiEnabled(boolean enabled)
    {
        if (wikiEnabled == enabled)
        {
            return;
        }
        wikiEnabled = enabled;
        if (!enabled)
        {
            if (reader.current() != null)
            {
                backToList();
            }
            setMethods(Collections.emptyList());
        }
        showView();
        feed.setEnabled(enabled);
        showDetails();
    }

    private void showView()
    {
        boolean showingStats = view.getSelectedIndex() == 3;
        filter.setEnabled(wikiEnabled && !showingStats);
        search.setEnabled(wikiEnabled || showingStats);
        body.removeAll();
        body.add(showingStats ? profile : wikiEnabled ? results : offline);
        body.revalidate();
        body.repaint();
    }

    private void readSelected()
    {
        Entry item = list.getSelectedValue();
        if (!wikiEnabled || item == null || reader.current() != null)
        {
            return;
        }
        remove(overview);
        add(reader, BorderLayout.CENTER);
        reader.load(item.method);
        revalidate();
        repaint();
        reader.focusGuide();
    }

    private void backToList()
    {
        reader.clear();
        remove(reader);
        add(overview, BorderLayout.CENTER);
        showDetails();
        revalidate();
        repaint();
        list.requestFocusInWindow();
    }

    @Override
    public void onActivate()
    {
        active = true;
        rescan.run();
        feed.activate();
    }

    @Override
    public void onDeactivate()
    {
        active = false;
        feed.deactivate();
    }

    void close()
    {
        active = false;
        feed.close();
        setPlayer(null);
    }

    private void updateStatus()
    {
        refresh.setEnabled(feed.available());
        source.setForeground(feed.failed() ? RED : DIM);
        source.setText(feed.status());
        if (feed.failed() && methods.isEmpty())
        {
            showDetails();
        }
    }

    void setMethods(List<WikiMethod> methods)
    {
        reader.invalidateCache();
        this.methods = methods;
        evaluate();
    }

    void scanning()
    {
        scanning = true;
        account.setText("Checking quests…");
        stats.setText("Reading your skills and quests…");
        showDetails();
    }

    void setPlayer(PlayerSnapshot player)
    {
        scanning = false;
        this.player = player;
        if (player == null)
        {
            if (reader.current() != null)
            {
                backToList();
            }
            account.setText("Log in to check your stats");
            stats.setText("Log in to see your skills and quests.");
        }
        else
        {
            account.setText((player.member ? "Member" : "F2P") + "  ·  Total " + player.levels.get("Total")
                + "  ·  " + player.levels.get("QP") + " QP");
        }
        evaluate();
    }

    private void evaluate()
    {
        entries.clear();
        if (player != null)
        {
            for (WikiMethod method : methods)
            {
                entries.add(new Entry(method, method.requirements.evaluate(player, method.members)));
            }
        }
        rebuild();
    }

    private void rebuild()
    {
        Entry previous = list.getSelectedValue();
        String query = search.getText().strip().toLowerCase(Locale.ENGLISH);
        int mode = view.getSelectedIndex();
        int status = filter.getSelectedIndex();
        int selection = -1;
        List<Entry> visible = new ArrayList<>();
        if (mode != 3)
        {
            for (Entry entry : entries)
            {
                WikiMethod method = entry.method;
                if (method.recurring() != (mode == 1) || method.supplies != (mode == 2)
                    || (status != 3 && status != entry.result.status().ordinal())
                    || !entry.searchText.contains(query))
                {
                    continue;
                }
                if (previous != null && previous.method.name.equals(method.name))
                {
                    selection = visible.size();
                }
                visible.add(entry);
            }
        }
        list.setValueIsAdjusting(true);
        try
        {
            model.clear();
            model.addAll(visible);
            if (!model.isEmpty())
            {
                list.setSelectedIndex(Math.max(selection, 0));
                list.ensureIndexIsVisible(list.getSelectedIndex());
            }
        }
        finally
        {
            list.setValueIsAdjusting(false);
        }
        count.setText(model.size() + (model.size() == 1 ? " method" : " methods"));
        if (mode == 3)
        {
            showStats(query);
        }
        if (model.isEmpty())
        {
            showDetails();
        }
    }

    private void showDetails()
    {
        Entry item = list.getSelectedValue();
        read.setVisible(wikiEnabled && view.getSelectedIndex() != 3);
        read.setEnabled(item != null);
        open.setText(item == null && reader.current() == null ? "All guides on OSRS Wiki" : "Open guide on OSRS Wiki");
        if (item == null)
        {
            details.setText(scanning ? "Reading your skills and quests…"
                : player == null ? "Log in to compare your character with the wiki."
                : methods.isEmpty() ? (feed.failed() ? "Wiki refresh failed. Retrying automatically while open." : "Loading live guides…")
                : "No matches. Try All or clear your search.");
        }
        else
        {
            WikiMethod m = item.method;
            StringBuilder info = new StringBuilder(m.name).append('\n').append(m.category)
                .append(m.members ? " · Members" : " · F2P");
            if (m.recurring())
            {
                info.append("\nRepeat every ").append(m.interval);
            }
            else
            {
                info.append(" · ").append(m.intensity);
            }
            if (m.supplies)
            {
                info.append("\nExcludes time to gather untradeable supplies.");
            }
            if (player != null && player.ironman)
            {
                info.append("\nIronman · GE profit may not apply.");
            }
            for (String missing : item.result.missing)
            {
                info.append("\nNeed ").append(missing);
            }
            for (String check : item.result.check)
            {
                info.append("\n• ").append(check);
            }
            if (!item.result.met.isEmpty())
            {
                info.append("\nMet · ").append(String.join(", ", item.result.met));
            }
            info.append("\nWiki estimate. Verify gear, supplies and starting cash.");
            details.setText(info.toString());
        }
        details.setCaretPosition(0);
    }

    private void showStats(String query)
    {
        read.setVisible(false);
        count.setText("My stats");
        if (player == null)
        {
            return;
        }
        StringBuilder text = new StringBuilder("Combat level " + player.levels.get("Combat") + "\n");
        for (Skill skill : PlayerSnapshot.SKILLS)
        {
            if (skill.getName().toLowerCase(Locale.ENGLISH).contains(query))
            {
                text.append(skill.getName()).append("   ").append(player.levels.get(skill.getName())).append('\n');
            }
        }
        for (QuestState state : new QuestState[]{QuestState.IN_PROGRESS, QuestState.NOT_STARTED, QuestState.FINISHED})
        {
            String header = state == QuestState.IN_PROGRESS ? "In progress" : state == QuestState.FINISHED ? "Finished" : "Not started";
            long total = player.quests.values().stream().filter(s -> s == state).count();
            text.append("\n").append(header).append(" (").append(total).append(")\n");
            Arrays.stream(Quest.values()).filter(q -> player.quests.get(q) == state)
                .map(Quest::getName).filter(n -> n.toLowerCase(Locale.ENGLISH).contains(query))
                .sorted(Comparator.naturalOrder()).forEach(name -> text.append("• ").append(name).append("\n"));
        }
        stats.setText(text.toString());
        stats.setCaretPosition(0);
    }

    private static JPanel pair(java.awt.Component left, java.awt.Component right)
    {
        JPanel row = new JPanel(new BorderLayout(4, 0));
        row.setOpaque(false);
        row.add(left);
        row.add(right, BorderLayout.EAST);
        return row;
    }

    private static JLabel label(String value, Color color)
    {
        JLabel label = new JLabel(value);
        label.putClientProperty("html.disable", true);
        label.setForeground(color);
        return label;
    }

    static JTextArea area()
    {
        JTextArea area = new JTextArea();
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setEditable(false);
        area.setBorder(BorderFactory.createEmptyBorder(6, 7, 6, 7));
        area.setBackground(ColorScheme.DARKER_GRAY_COLOR);
        area.setForeground(Color.WHITE);
        return area;
    }

    static JScrollPane scroll(java.awt.Component view)
    {
        JScrollPane pane = new JScrollPane(view, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        pane.setBorder(null);
        pane.getVerticalScrollBar().setUnitIncrement(22);
        return pane;
    }

    private static final class Entry
    {
        final WikiMethod method;
        final Requirements.Result result;
        final String searchText;

        Entry(WikiMethod method, Requirements.Result result)
        {
            this.method = method;
            this.result = result;
            searchText = (method.name + " " + method.category + " " + method.intensity
                + " " + result.met + result.missing + result.check).toLowerCase(Locale.ENGLISH);
        }
    }

    private static final class Row extends JPanel implements ListCellRenderer<Entry>
    {
        private final JLabel price = label("", GOLD);
        private final JLabel category = label("", DIM);
        private final JLabel badge = label("", GREEN);
        private final JTextArea name = area();

        Row()
        {
            super(new BorderLayout(0, 3));
            price.setFont(price.getFont().deriveFont(Font.BOLD, 13f));
            badge.setFont(badge.getFont().deriveFont(11f));
            badge.setHorizontalAlignment(SwingConstants.RIGHT);
            name.setBorder(null);
            name.setOpaque(false);
            add(name, BorderLayout.CENTER);
            category.setFont(category.getFont().deriveFont(11f));
            JPanel meta = new JPanel(new GridLayout(2, 1, 0, 2));
            meta.setOpaque(false);
            meta.add(category);
            meta.add(pair(price, badge));
            add(meta, BorderLayout.SOUTH);
        }

        @Override
        public java.awt.Component getListCellRendererComponent(JList<? extends Entry> list, Entry entry,
            int index, boolean selected, boolean focused)
        {
            WikiMethod method = entry.method;
            Requirements.Status status = entry.result.status();
            Color color = status == Requirements.Status.READY ? GREEN : status == Requirements.Status.CHECK ? GOLD : RED;
            setBackground(selected ? new Color(0x41464A) : ColorScheme.DARKER_GRAY_COLOR);
            setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 3, 0, BG),
                BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 3, 0, 0, selected ? GOLD : getBackground()),
                    BorderFactory.createEmptyBorder(6, 6, 6, 7))));
            name.setText(method.name);
            category.setText(method.recurring() ? "Repeat · " + method.interval
                : method.category.replace("/", " / ") + "  ·  " + (method.members ? "Members" : "F2P"));
            price.setText(GP.format(method.profit) + (method.recurring() ? " gp/run" : " gp/hr"));
            badge.setForeground(color);
            badge.setText(status.label);
            return this;
        }
    }
}
