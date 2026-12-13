package com.rsmoneyguide;

import com.google.gson.Gson;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.ListDataEvent;
import javax.swing.event.ListDataListener;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;
import static org.junit.Assert.*;

public class PanelTest
{
    private static <T> List<T> find(Container parent, Class<T> type)
    {
        List<T> found = new ArrayList<>();
        for (Component child : parent.getComponents())
        {
            if (type.isInstance(child))
            {
                found.add(type.cast(child));
            }
            else if (child instanceof Container)
            {
                found.addAll(find((Container) child, type));
            }
        }
        return found;
    }

    private static String row(String title, int gp, String access)
    {
        return "<tr><td><a title=\"Money making guide/" + title + "\">X</a></td><td data-sort-value=\"" + gp
            + "\">rate</td><td>None</td><td>Processing</td><td>Low</td><td><img alt=\"" + access + "\"></td></tr>";
    }

    private static void click(Container panel, String caption)
    {
        find(panel, JButton.class).stream().filter(b -> caption.equals(b.getText()))
            .findFirst().orElseThrow().doClick(0);
    }

    @Test
    public void doubleClickReadsTheClickedMethodAndBrowserButtonFollowsIt() throws Exception
    {
        List<WikiMethod> methods = WikiMethod.parse("<table><tr><th>Method</th><th>Hourly profit</th>"
            + "<th>Skills</th><th>Category</th><th>Intensity</th><th>Members</th></tr>"
            + row("Other method", 3000, "Members") + row("Creating crystal keys", 2000, "Members") + "</table>");
        methods.forEach(m -> m.requirements = new Requirements("", ""));
        List<String> links = new ArrayList<>();
        AtomicReference<String> requested = new AtomicReference<>();
        String article = "<table class=\"wikitable mmg-table\"><tr><th>Requirements</th></tr>"
            + "<tr><th>Items</th></tr><tr><td>Halves</td></tr><tr><th>Results</th></tr>"
            + "<tr><th>Profit</th><th>Experience gained</th></tr><tr><td>2000</td><td>None</td></tr>"
            + "</table><p>Combine the halves.</p><table class=\"navbox\">Unrelated</table>";
        String json = new Gson().toJson(Map.of("parse", Map.of("text", article)));
        OkHttpClient http = new OkHttpClient.Builder().addInterceptor(chain ->
        {
            requested.set(chain.request().url().queryParameter("page"));
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(ResponseBody.create(null, json)).build();
        }).build();
        ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
        AtomicReference<MoneyGuidePanel> current = new AtomicReference<>();
        try
        {
            SwingUtilities.invokeAndWait(() ->
            {
                MoneyGuidePanel panel = new MoneyGuidePanel(new WikiClient(http, new Gson()), worker, () -> {}, links::add);
                current.set(panel);
                click(panel, "All guides on OSRS Wiki");
                assertTrue(find(panel, JTextArea.class).stream().anyMatch(t -> t.getText().contains(MoneyGuideConfig.WARNING)));
                panel.configureWiki(false, () -> panel.setWikiEnabled(true));
                click(panel, "Enable live wiki");
                panel.setMethods(methods);
                panel.setPlayer(new PlayerSnapshot(true, false, Map.of("Total", 100, "QP", 1), Map.of()));
                JList<?> list = find(panel, JList.class).get(0);
                list.setSize(220, 400);
                list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_CLICKED, 1L, 0, 20, 350, 2, false, MouseEvent.BUTTON1));
                assertTrue(find(panel, JTabbedPane.class).isEmpty());
                list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_CLICKED, 2L, 0, 20, 100, 2, false, MouseEvent.BUTTON1));
                assertEquals(1, find(panel, JTabbedPane.class).size());
                click(panel, "Open guide on OSRS Wiki");
            });
            worker.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertEquals("Money making guide/Creating crystal keys", requested.get());
            SwingUtilities.invokeAndWait(() ->
            {
                MoneyGuidePanel panel = current.get();
                JTabbedPane tabs = find(panel, JTabbedPane.class).get(0);
                List<JTextArea> text = find(tabs, JTextArea.class);
                assertEquals("Combine the halves.", text.get(0).getText());
                assertEquals("Items\nHalves", text.get(1).getText());
                assertEquals("Profit\n2000\n\nExperience gained\nNone", text.get(2).getText());
                click(panel, "Back to list");
                assertEquals(1, find(panel, JList.class).get(0).getSelectedIndex());
                click(panel, "Open guide on OSRS Wiki");
                click(panel, "Read guide");
                // Cached guide is available synchronously, without another worker round-trip.
                assertEquals("Combine the halves.", find(find(panel, JTabbedPane.class).get(0), JTextArea.class).get(0).getText());
                panel.setPlayer(null);
                assertTrue(find(panel, JTabbedPane.class).isEmpty());
                panel.close();
            });
            String expected = WikiMethod.GUIDE + "/Creating_crystal_keys";
            assertEquals(List.of(WikiMethod.GUIDE, expected, expected), links);
        }
        finally
        {
            worker.shutdownNow();
        }
    }

    @Test
    public void filtersHundredsOfRowsInBatchesWithoutNetworkWork() throws Exception
    {
        StringBuilder table = new StringBuilder("<table><tr><th>Method</th><th>Hourly profit</th>"
            + "<th>Skills</th><th>Category</th><th>Intensity</th><th>Members</th></tr>");
        for (int i = 0; i < 500; i++)
        {
            table.append(row("Gather " + i, 1000 + i, "Free-to-play"));
        }
        List<WikiMethod> methods = WikiMethod.parse(table.append("</table>").toString());
        methods.forEach(m -> m.requirements = new Requirements("", ""));
        SwingUtilities.invokeAndWait(() ->
        {
            MoneyGuidePanel panel = new MoneyGuidePanel(new WikiClient(new OkHttpClient(), new Gson()),
                work -> fail("Unexpected network work"), () -> {});
            panel.onActivate();
            panel.scanning();
            panel.setPlayer(new PlayerSnapshot(true, false, Map.of("Total", 300, "QP", 5), Map.of()));
            panel.onDeactivate();
            panel.setWikiEnabled(true);
            JList<?> list = find(panel, JList.class).get(0);
            int[] events = {0};
            list.getModel().addListDataListener(new ListDataListener()
            {
                public void intervalAdded(ListDataEvent e) { events[0]++; }
                public void intervalRemoved(ListDataEvent e) { events[0]++; }
                public void contentsChanged(ListDataEvent e) { events[0]++; }
            });
            panel.setMethods(methods);
            assertEquals(500, list.getModel().getSize());
            find(panel, JTextField.class).get(0).setText("gather 4");
            assertEquals(111, list.getModel().getSize());
            assertTrue(events[0] <= 3);
            panel.setWikiEnabled(false);
            assertEquals(0, list.getModel().getSize());
            assertTrue(find(panel, JList.class).isEmpty());
            panel.close();
        });
    }

    @Test
    public void filtersLogoutAndSwitchingAccount() throws Exception
    {
        List<WikiMethod> methods = WikiMethod.parse("<table><tr><th>Method</th><th>Hourly profit</th>"
            + "<th>Skills</th><th>Category</th><th>Intensity</th><th>Members</th></tr>"
            + row("High profit", 3000, "Members") + row("Check gear", 2000, "Free-to-play")
            + row("Simple", 1000, "Free-to-play") + "</table>");
        methods.get(0).requirements = new Requirements("Magic=60 BONE_VOYAGE", "");
        methods.get(1).requirements = new Requirements("", "Verify access");
        methods.get(2).requirements = new Requirements("", "");
        PlayerSnapshot main = new PlayerSnapshot(true, false, Map.of("Magic", 60, "Total", 300, "QP", 35),
            Map.of(Quest.BONE_VOYAGE, QuestState.FINISHED));
        PlayerSnapshot alt = new PlayerSnapshot(false, false, Map.of("Magic", 5, "Total", 70, "QP", 0),
            Map.of(Quest.BONE_VOYAGE, QuestState.NOT_STARTED));
        ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
        try
        {
            SwingUtilities.invokeAndWait(() ->
            {
                MoneyGuidePanel panel = new MoneyGuidePanel(new WikiClient(new OkHttpClient(), new Gson()), worker, () -> {});
                panel.setWikiEnabled(true);
                panel.setMethods(methods);
                JList<?> list = find(panel, JList.class).get(0);
                List<JComboBox> combos = find(panel, JComboBox.class);
                JTextField search = find(panel, JTextField.class).get(0);
                assertEquals(0, list.getModel().getSize());
                panel.setPlayer(main);
                assertEquals(2, list.getModel().getSize());
                search.setText("bone voyage");
                assertEquals(1, list.getModel().getSize());
                search.setText("");
                panel.setPlayer(null);
                assertEquals(0, list.getModel().getSize());
                panel.setPlayer(alt);
                assertEquals(1, list.getModel().getSize());
                combos.get(1).setSelectedIndex(1);
                assertEquals(1, list.getModel().getSize());
                combos.get(1).setSelectedIndex(2);
                assertTrue(find(panel, JTextArea.class).stream().anyMatch(t -> t.getText().contains("Need Membership")));
                combos.get(0).setSelectedIndex(3);
                JTextArea profile = find(panel, JTextArea.class).get(0);
                assertTrue(profile.getText().contains("Not started (1)"));
                assertTrue(profile.getText().contains("Bone Voyage"));
                panel.close();
                assertFalse(profile.getText().contains("Bone Voyage"));
            });
        }
        finally
        {
            worker.shutdownNow();
        }
    }
}
