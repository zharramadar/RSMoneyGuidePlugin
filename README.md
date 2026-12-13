# Money Guide

Money Guide is a RuneLite plugin by [zharramadar](https://github.com/zharramadar) for Old School RuneScape. It compares your character’s skills, quests, membership and achievement diaries with the [OSRS Wiki money-making guide](https://oldschool.runescape.wiki/w/Money_making_guide), then ranks methods by estimated profit.

The default view shows methods marked **Ready**, with the highest estimated hourly profit first.

## Getting started on Windows

Money Guide runs in a separate development copy of RuneLite. It is currently unavailable through the RuneLite Plugin Hub. Install a Java Development Kit (JDK) between versions 17 and 25 before you begin.

1. Open the project folder and double-click **Run Money Guide.bat**. The first launch may take a few minutes while Gradle downloads the required files. Leave the console window open while you play.
2. Sign in to RuneLite. If you use a Jagex account, open the account panel in the sidebar and select **Add Jagex Account**. See [RuneLite’s account setup guide](https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts) for details.
3. Select the **gold coin stack** in the sidebar. If the icon is missing, enable **Money Guide** in RuneLite’s plugin list.
4. Read the privacy notice and select **Enable live wiki**. Allow a few seconds for the first quest check and guide download.

You can use **My stats** without enabling wiki access. Money Guide does not require WikiSync.

## Finding a method

Use the first menu to choose how to compare methods. Each list starts with the highest estimated profit in gold pieces (GP).

| View | What it shows |
| --- | --- |
| **Hourly** | Estimated GP per hour. |
| **Recurring** | Estimated GP per run and how long you must wait before repeating it. |
| **Supplies** | Estimated GP per hour, excluding the time needed to gather untradeable supplies. |
| **My stats** | Your base skill levels and quests grouped by progress. Quest counts include miniquests and individual quest stages tracked by RuneLite. |

Use the second menu to filter methods by their requirements.

| Filter | Meaning |
| --- | --- |
| **Ready** | Your character meets all the requirements the plugin can verify for the listed setup. |
| **Check** | A recommendation is unmet or a condition needs your confirmation, such as an active Slayer task or progress within a quest. |
| **Locked** | Your character is missing at least one known requirement. Select the method to see what is missing. |
| **All** | Shows every method in the selected view, regardless of status. |

If a method is missing from **Ready**, select **All** and search for its name. You can also search by skill, quest, diary, category or intensity.

For example, search for `Tan Leather` and select **Casting Tan Leather**. The panel shows whether you have level 78 Magic, have completed *Lunar Diplomacy* and have completed the hard tasks in the Fremennik Diary.

### Reading a guide

Select a method to review its requirements. Double-click the row, press **Enter** or select **Read guide** to open it in the sidebar.

- **Guide** explains the steps.
- **Setup** lists the requirements and supplies.
- **Results** shows the estimated costs, outputs and profit.

Select **Reload** to request an updated copy. For images and interactive calculators, select **Open guide on OSRS Wiki**. To return to the rankings, select **Back to list** or press **Escape**.

**Profit estimates depend on the wiki’s assumptions.** Before spending GP, check the equipment, starting funds, supplies and trade limits for the method. Your actual earnings will depend on market prices and how quickly you complete each run. Grand Exchange values may be less useful for Ironman accounts.

## How updates work

Money Guide refreshes the rankings **every 15 minutes** while the panel is open. If an update is due when you reopen the panel, it starts automatically. You can also select **Refresh** once per minute.

The first refresh checks the full list of guide revisions. Subsequent refreshes usually need one request, even when prices change. The plugin checks for edits to individual guides so it can detect changes to quest requirements even when the profit table looks the same. If it cannot verify the edit history, it checks the full list again.

If an update fails, the last complete rankings remain visible with a red **Stale** timestamp. The plugin retries automatically while the panel is open. A new session needs a successful download before it can display estimates.

## Privacy

Money Guide reads your character’s progress directly from RuneLite and clears it when you log out. The plugin does not send your character name, account identifiers, levels, quest progress or search terms to the wiki.

With live updates enabled, the OSRS Wiki receives your IP address, the plugin name and version, and the names of the public pages requested. To stop these requests, turn off **Money Guide → Live wiki data** in RuneLite’s plugin settings.

## Build and test

The Windows launcher checks for JDK 25 in Program Files before using Gradle’s usual Java settings. To launch from PowerShell, set `JAVA_HOME` to a supported JDK and run `.\gradlew.bat run` in the project folder. The plugin targets Java 11.

The standard build runs the local tests and saves the plugin JAR in `build/libs`.

```powershell
.\gradlew.bat build
```

To include the live OSRS Wiki integration test, run the following commands in a new PowerShell session.

```powershell
$env:RSMONEY_LIVE = '1'
.\gradlew.bat build --rerun-tasks
```

<details>
<summary>Technical notes on wiki updates and requirements</summary>

Each refresh retrieves the current method list and prices. The plugin compares up to 200 [recent wiki changes](https://www.mediawiki.org/wiki/API:RecentChanges) with the last complete refresh. It retrieves new or edited guides in groups of up to 40. A gap in the edit history or a new log entry, such as a page move, triggers a full revision check.

The combined request uses MediaWiki’s [deprecated `rvparse` option](https://www.mediawiki.org/wiki/API:Revisions). If the wiki stops returning rendered revisions, the plugin uses the regular page parser and full revision checks. Major changes to the wiki’s layout may require a plugin update.

The plugin requests a one-minute cache lifetime for public responses. It keeps up to eight guides in memory for five minutes and clears them when the rankings refresh successfully. **Reload** bypasses the in-memory copy. Failed refreshes are retried after 2, 4, 8 and then 15 minutes, subject to longer delays requested by the wiki.

The [reviewed requirements](src/main/resources/com/rsmoneyguide/reviewed.tsv) record how the plugin interprets complex conditions. The plugin checks the guide revision and skill tags before reusing an interpretation. After an edit, it checks whether the relevant fields and tags still match. Uncertain conditions appear under **Check** unless another requirement makes the method **Locked**.

In the requirements file, spaces separate required conditions and `|` separates alternatives. The prefix `~` marks a recommendation. A quest normally requires completion. The prefixes `+`, `*` and `!` indicate a quest that must be started, a milestone within a quest, and a quest that must remain unstarted, respectively.

See the [version 1.0.1 compliance and performance review](docs/review.md) for earlier measurements and testing details.

</details>

## License and attribution

The plugin code is available under the [BSD 2-Clause License](LICENSE).

The requirement data is adapted from the work of OSRS Wiki contributors under [CC BY-NC-SA 3.0](https://creativecommons.org/licenses/by-nc-sa/3.0/). The [data notice](src/main/resources/com/rsmoneyguide/NOTICE.txt) explains how to find the source revisions.

This plugin was constructed using ChatGPT 6.2.
