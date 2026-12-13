# Money Guide 1.0.1 review

Reviewed on December 13, 2026 against RuneLite 1.13.10. This is a local review. The [Plugin Hub reviewers](https://github.com/runelite/runelite/wiki/Plugin-Hub-Review) decide whether to accept a submission.

## Findings and fixes

| Area | Findings and changes |
| --- | --- |
| Consent | The panel previously started wiki requests on opening. Live data now defaults to off. Both the panel and the RuneLite configuration explain the IP address disclosure. The setting names the wiki and explains that requested pages are visible to it. The panel offers a local stats view before consent. See [Plugin Hub disclosures](https://github.com/runelite/runelite/wiki/Information-about-the-Plugin-Hub) and the [example plugin configuration guidance](https://github.com/runelite/example-plugin/blob/master/AGENTS.md#config). |
| Player data | Only the game thread reads the character. Public queries use the guide index, revision cursors and public guide names. Stats, character names, account identifiers, search terms and eligibility decisions stay out of the requests. No telemetry or WikiSync integration. Logout clears the profile. |
| Outbound traffic | The HTTP client derives from RuneLite’s injected OkHttp client, uses its cache and disables HTTP redirects. Requests use HTTPS GET to the OSRS Wiki API. A selected guide name is URL encoded. User-initiated browser links use a fixed wiki path through RuneLite’s LinkBrowser. Remote markup is converted to plain text. |
| Freshness | Reopening the panel no longer forces a refresh after one minute. Successful refreshes are due every 15 minutes while visible, or on reopening if overdue. Manual refresh is available after 60 seconds. Public requests ask for 60 seconds of HTTP caching. The wiki may also cache its own prices. |
| Load | A successful unchanged refresh used three API calls in the live check. The plugin stops paging when all relevant revision IDs are found. New and edited sources use batches of up to 40 titles. Guide reads are on demand. Up to eight text guides are reused for five minutes or until the next successful feed refresh. Reload bypasses that memory cache. |
| Failures | A shared limiter targets one API call per second. Failures use automatic retry intervals of 2, 4, 8 and 15 minutes. HTTP 429 and 503 and MediaWiki rate limits or replication lag pause both readers, honoring longer Retry-After values. Disabling wiki access cancels pending calls and discards late results. An incomplete refresh keeps the previous list marked stale. |
| Threading | Network and parsing tasks run serially on OkHttp’s pool. A one-shot Swing timer handles the button cooldown and next refresh. The plugin avoids blocking [RuneLite’s single scheduled worker](https://github.com/runelite/runelite/blob/master/runelite-client/src/main/java/net/runelite/client/RuneLiteModule.java). Skill and quest events never trigger HTTP. |
| Packaging | The [standard Hub build](https://github.com/runelite/plugin-hub#build-type) is selected. The runtime adds no dependencies beyond RuneLite’s classpath. The JAR contains 22 Java 11 classes, its manifest, the reviewed requirements and their attribution. The development launcher and test fixtures stay outside it. |

The review compared the main sources and compiled references with RuneLite’s [rejected features and restricted APIs](https://github.com/runelite/runelite/wiki/Rejected-or-Rolled-Back-Features). The checks found no direct use of reflection, native access, process execution, game input automation, packet actions, desktop browsing, file storage APIs, separate HTTP stacks or new Gson constructors in the plugin. The plugin reads quest states through RuneLite’s Quest API. Networking and the underlying client script used to read quests remain relevant to review. The plugin creates no game overlays, combat cues or menu actions.

## Performance measurements

| Measurement | 1.0.0 | 1.0.1 |
| --- | ---: | ---: |
| Maximum quest reads per game tick on this client | 221 | 32 |
| Search list model notifications in 60 edits | 36,370 | 200 |
| Median time per search edit | 4.93 ms | 1.12–1.21 ms |
| 95th percentile per search edit | 1,059 ms | 2.94–4.13 ms |
| Sum of result counts over the edits | 16,030 | 16,030 |

The search comparison used the same captured 548-method index, a synthetic member with level 70 skills and all quests finished, and the Hourly / All view. Each JVM used JDK 25 with FlatDarkLaf offscreen. After 24 warmup edits, five passes used “k”, “ki”, “kil”, “kill”, “killing”, an empty query, “min”, “mining”, “magic”, “nature”, “bone voyage” and an empty query. Times cover synchronous Swing search and list work, excluding screen painting. There was one baseline run and three final JAR runs. These are local measurements. Game frame times were not measured.

A complete initial quest scan takes seven game ticks for the 221 entries in this version. The panel publishes only a complete quest map. A level change can reuse that map. The 500-row regression test checks batched model updates without relying on machine-specific timing.

## Verification and limits

- The full build passed 25 tests, including the opt-in live integration test. The live result contained 506 hourly methods, 34 recurring methods and 8 methods involving untradeable supplies. The reader separately fetched Creating crystal keys and checked its instructions, setup and results.
- A separate replay matched all 548 bundled interpretations against captured revision IDs, skill tags and requirement field fingerprints. This checks their source versions. Complex conditions and item availability can still require manual verification.
- Synthetic responses covered new, changed and withdrawn methods, older source text than the revision index, changing prices, invalid markup, throttling, cancellation and stale results. Swing tests covered account changes, guide opening and browser link targets. The new build has not been tested in a logged-in game session.
- The plugin bounds each response to 8 MiB, the index to 2,000 methods and revision pagination to 20 pages. A guide over 100,000 displayed characters can still be opened in the browser. Substantial format changes can require parser updates.
- The plugin author is zharramadar. The [BSD 2-Clause license](../LICENSE) covers the code and the [wiki data notice](../src/main/resources/com/rsmoneyguide/NOTICE.txt) covers the adapted data. Plugin Hub submission is a separate step.

See [build instructions](../README.md#build-and-test) for the offline and live suites.
