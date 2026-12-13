package com.rsmoneyguide;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.StatChanged;
import net.runelite.api.events.VarbitChanged;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@PluginDescriptor(
    name = "Money Guide",
    description = "Rank live OSRS Wiki money makers for your character",
    tags = {"money", "profit", "wiki", "gp", "skills", "quests"}
)
public class MoneyGuidePlugin extends Plugin
{
    private static final Logger LOG = LoggerFactory.getLogger(MoneyGuidePlugin.class);
    @Inject private Client client;
    @Inject private ClientToolbar toolbar;
    @Inject private ConfigManager configManager;
    @Inject private MoneyGuideConfig config;
    @Inject private OkHttpClient http;
    @Inject private Gson gson;

    private CompletableFuture<Void> work = CompletableFuture.completedFuture(null);
    private NavigationButton navigation;
    private volatile MoneyGuidePanel panel;
    private volatile PlayerSnapshot last;
    private volatile boolean rescan;
    private volatile boolean levelsChanged;
    private int ticksUntilScan;
    private QuestScan scan;

    @Provides
    MoneyGuideConfig provideConfig(ConfigManager manager)
    {
        return manager.getConfig(MoneyGuideConfig.class);
    }

    @Override
    protected void startUp()
    {
        panel = new MoneyGuidePanel(new WikiClient(http, gson), this::enqueue, () -> rescan = true);
        panel.configureWiki(config.liveWiki(),
            () -> configManager.setConfiguration(MoneyGuideConfig.GROUP, MoneyGuideConfig.LIVE, true));
        navigation = NavigationButton.builder().tooltip("Money Guide").icon(icon())
            .panel(panel).priority(6).build();
        toolbar.addNavigation(navigation);
    }

    // Enqueued only from Swing. Serialize requests on OkHttp without occupying RuneLite's shared scheduler.
    private void enqueue(Runnable request)
    {
        work = work.thenRunAsync(request, http.dispatcher().executorService()).exceptionally(error ->
        {
            LOG.debug("Unexpected wiki task failure", error);
            return null;
        });
    }

    @Override
    protected void shutDown()
    {
        MoneyGuidePanel current = panel;
        panel = null;
        last = null;
        scan = null;
        toolbar.removeNavigation(navigation);
        current.close();
        navigation = null;
    }

    @Subscribe
    public void onConfigChanged(ConfigChanged event)
    {
        if (MoneyGuideConfig.GROUP.equals(event.getGroup()) && MoneyGuideConfig.LIVE.equals(event.getKey()))
        {
            MoneyGuidePanel current = panel;
            SwingUtilities.invokeLater(() ->
            {
                if (current != null && current == panel)
                {
                    current.setWikiEnabled(config.liveWiki());
                }
            });
        }
    }

    @Subscribe
    public void onGameStateChanged(GameStateChanged event)
    {
        GameState state = event.getGameState();
        if (state != GameState.LOGGED_IN && state != GameState.LOADING && (last != null || scan != null))
        {
            scan = null;
            last = null;
            publish(null);
        }
    }

    @Subscribe
    public void onStatChanged(StatChanged event)
    {
        PlayerSnapshot snapshot = last;
        Skill skill = event.getSkill();
        if (snapshot != null && PlayerSnapshot.SKILLS.contains(skill)
            && snapshot.levels.getOrDefault(skill.getName(), 0) != event.getLevel())
        {
            levelsChanged = true;
        }
    }

    @Subscribe
    public void onVarbitChanged(VarbitChanged event)
    {
        if (event.getVarpId() == VarPlayerID.QP)
        {
            rescan = true;
        }
        else if (event.getVarpId() == VarPlayerID.ACCOUNT_CREDIT || PlayerSnapshot.DIARY_IDS.contains(event.getVarbitId()))
        {
            levelsChanged = true;
        }
    }

    @Subscribe
    public void onGameTick(GameTick tick)
    {
        MoneyGuidePanel current = panel;
        if (current == null || !current.active || client.getGameState() != GameState.LOGGED_IN
            || client.getLocalPlayer() == null)
        {
            return;
        }

        // Quest.getState invokes a client script. Spread the calls across ticks, including at login.
        // Check periodically because starting a quest doesn't necessarily change quest points.
        QuestScan currentScan = scan;
        if (rescan || ticksUntilScan-- <= 0 || (last == null && currentScan == null))
        {
            rescan = false;
            ticksUntilScan = 49;
            currentScan = new QuestScan();
            scan = currentScan;
            if (last == null)
            {
                SwingUtilities.invokeLater(() ->
                {
                    if (panel == current && last == null)
                    {
                        current.scanning();
                    }
                });
            }
        }
        Map<Quest, QuestState> quests = null;
        if (currentScan != null)
        {
            quests = currentScan.advance(quest -> quest.getState(client));
            if (quests != null)
            {
                scan = null;
            }
        }
        if (quests == null)
        {
            if (!levelsChanged || last == null)
            {
                return;
            }
            quests = last.quests;
        }
        levelsChanged = false;
        PlayerSnapshot next = PlayerSnapshot.capture(client, quests);
        if (!next.sameAs(last))
        {
            last = next;
            publish(next);
        }
    }

    private void publish(PlayerSnapshot snapshot)
    {
        MoneyGuidePanel current = panel;
        if (current != null)
        {
            SwingUtilities.invokeLater(() ->
            {
                if (panel == current)
                {
                    current.setPlayer(snapshot);
                }
            });
        }
    }

    private static BufferedImage icon()
    {
        BufferedImage icon = new BufferedImage(18, 18, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = icon.createGraphics();
        for (int i = 0; i < 3; i++)
        {
            int y = 10 - 3 * i;
            g.setColor(new Color(0xAA641D));
            g.fillRoundRect(1, y, 16, 7, 5, 5);
            g.setColor(new Color(0xFFC04A));
            g.fillOval(1, y - 1, 16, 6);
            g.setColor(new Color(0xFFE399));
            g.fillOval(3, y, 11, 3);
        }
        g.dispose();
        return icon;
    }
}
