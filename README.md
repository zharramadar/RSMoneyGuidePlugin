# Money Guide

A RuneLite plugin by [zharramadar](https://github.com/zharramadar) that ranks methods from the [OSRS Wiki money-making guide](https://oldschool.runescape.wiki/w/Money_making_guide) by estimated profit for the logged-in character. Open the coin stack in the sidebar to get started.

## Run on Windows

1. Double-click **Run Money Guide.bat** in this folder. It starts a separate development copy of RuneLite. Leave the console open while playing. Gradle downloads dependencies on first launch.
2. Sign in inside RuneLite. For a Jagex account, use the sidebar account panel and select **Add Jagex Account**. See [RuneLite’s Jagex account instructions](https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts).
3. Open the gold coin stack. If hidden, enable **Money Guide** in RuneLite’s plugin list.
4. Review the privacy notice and choose **Enable live wiki** once. The same option is available under **Money Guide → Live wiki data**. Turning it off stops pending downloads. **My stats** still works offline.

The launcher looks for the JDK 25 installation in Program Files, then uses the normal Gradle Java lookup. Gradle 9.2.1 needs a JDK from 17 through 25. Plugin bytecode targets Java 11. For a manual launch, run `.\gradlew.bat run` from this directory with `JAVA_HOME` set to a supported JDK.

This project has not been published to the [RuneLite Plugin Hub](https://github.com/runelite/plugin-hub). The small JAR under `build/libs` contains only the plugin. Use the development launcher to load it.

## Read the results

- **Hourly** ranks estimated GP per hour, highest first. **Recurring** ranks GP per run and shows the recurrence interval. **Supplies** ranks hourly methods whose rates exclude gathering untradeable supplies.
- **Ready** means the tracked checks pass for the wiki's setup. **Check** includes unmet recommendations, partial quest milestones and uncertain conditions such as Slayer tasks or access to a workshop. **Locked** has a known unmet requirement. **All** combines these statuses.
- Search by method, category, intensity, skill or quest. Select a row to see its checks. Double-click it, press Enter or choose **Read guide** to load the current guide in the sidebar. Use **Guide**, **Setup** and **Results** to switch between instructions, requirements and the profit breakdown. Choose **Back to list** or press Escape to return.
- **Open guide on OSRS Wiki** opens the selected guide in your default browser, including images and interactive calculations. The sidebar shows a text version. The reader requests the selected public guide by name. It keeps up to eight rendered guides for five minutes in memory and clears them on a successful list refresh. **Reload** bypasses this in-memory copy. An open guide stays in place while you read.
- **My stats** shows base levels and RuneLite's quest entries grouped by state. Counts include miniquests and quest subparts.

Rates are market estimates. Check supplies, equipment, capital, trade limits, current assignments and the specific route before investing. Requirements target the setup behind the rate. Slower routes or temporary boosts can change what is possible. Grand Exchange profit can be misleading on an Ironman.

## What stays current

Once enabled, the first opening fetches the public wiki guide. The panel checks again every 15 minutes while visible or on reopening when due. **Refresh** allows an earlier update once per minute. A failed refresh keeps the last complete rankings in memory with a red stale timestamp. Automatic retries wait 2, 4, 8 and then 15 minutes. A longer server-requested pause takes priority. A fresh session needs a successful request to show rates.

The plugin requests a one-minute HTTP cache lifetime for public data. RuneLite and the wiki can reuse those responses. Wiki estimates also depend on the wiki’s own price and page updates.

Every refresh gets the method list, prices, categories, intervals, membership and skill tags from the wiki. It checks guide revision IDs using the MediaWiki index and fetches new or edited guide sources in batches. A removed row disappears on the next successful refresh. Prices and rankings are never bundled.

[reviewed.tsv](src/main/resources/com/rsmoneyguide/reviewed.tsv) records interpretations of complex requirements by guide name, revision and source fingerprints. The plugin reuses an interpretation only when the revision and skill tags match, or after confirming that an edit left the skill, quest and other requirement fields and tags unchanged. New requirements are parsed from the live templates. Ambiguous conditions go to **Check** unless another known requirement already puts the method in **Locked**. If the revision index is newer than the returned source, the plugin flags the method for review. Major wiki layout changes may require a plugin update.

Account checks use local RuneLite APIs for base levels, combat, total, free skill total, quest points, quest states, membership and selected diary tiers. The panel checks on activation, relevant changes and roughly every 30 seconds while open. The first quest scan takes about seven game ticks. Logout clears character data. No WikiSync connection is needed.

The plugin sends no player name, account identifier, levels, quest data or search terms. The wiki receives normal web requests including your IP address, a client identifier and public page names. Browser links always require a click and use the default browser.

See the [compliance and performance review](docs/review.md) for measurements, review criteria and limits.

## Build and test

From PowerShell with a supported JDK, run the offline-fixture tests and build the JAR with

```powershell
.\gradlew.bat build
```

To include a live integration check against the public wiki, run

```powershell
$env:RSMONEY_LIVE = '1'
.\gradlew.bat build --rerun-tasks
```

In the reviewed data, spaces join required clauses and `|` separates alternatives. A leading `~` marks a suggestion. Quest constants require completion unless prefixed with `+` for started, `*` for a milestone, or `!` for a quest that must remain unfinished and unstarted to pass automatically. Diary names use the region and tier. An in-progress milestone needs manual confirmation.

## License and attribution

The plugin code is available under the [BSD 2-Clause License](LICENSE).

The requirement data is adapted from OSRS Wiki contributors under [CC BY-NC-SA 3.0](https://creativecommons.org/licenses/by-nc-sa/3.0/). See the [data notice](src/main/resources/com/rsmoneyguide/NOTICE.txt) for revision links.
