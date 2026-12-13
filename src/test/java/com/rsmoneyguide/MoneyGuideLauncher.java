package com.rsmoneyguide;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class MoneyGuideLauncher
{
    public static void main(String[] args) throws Exception
    {
        ExternalPluginManager.loadBuiltin(MoneyGuidePlugin.class);
        RuneLite.main(args);
    }
}
