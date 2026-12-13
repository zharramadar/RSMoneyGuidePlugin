package com.rsmoneyguide;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup(MoneyGuideConfig.GROUP)
public interface MoneyGuideConfig extends Config
{
    String GROUP = "rsmoneyguide";
    String LIVE = "liveWiki";
    String WARNING = "This feature submits your IP address to a 3rd-party server not controlled or verified by RuneLite developers";

    @ConfigItem(
        keyName = LIVE,
        name = "Live wiki data",
        description = "Fetch public rates, requirements and selected guides from oldschool.runescape.wiki. "
            + "The wiki sees your IP and requested pages. Character data stays local.",
        warning = WARNING
    )
    default boolean liveWiki()
    {
        return false;
    }
}
