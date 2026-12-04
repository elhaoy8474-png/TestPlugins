
# CloudStream Extension Repository Research

**Snapshot date:** 2026-12-04  
**Purpose:** Persistent engineering reference for future extension work in this repository, especially Asia2TV playback reliability.  
**Scope:** 11 repository manifests supplied by the project owner, plus source-level inspection of repositories where Kotlin source was publicly available.

> Counts are manifest entries, not unique extensions across all repositories. The same provider can appear in several repositories and may have different versions, code, or status values. Manifest presence does not prove that a plugin currently works in the CloudStream app.

## Executive summary

- Inspected **11 repositories** and **297 manifest entries** in total.
- The strongest directly relevant implementation references are:
  1. **3rabi / Asia2tv 2** — a concrete multi-step episode → watch page → server list → extractor flow.
  2. **CS-AR / TopCinema** — season-aware episode construction and AJAX-based server resolution.
  3. **CS-AR / MyCima** — multiple player/download candidates, URL unwrapping, and concurrent extractor resolution.
  4. **CS-AR / Akwam** — dynamic domain correction, season/episode parsing, and watch-page navigation.
- **BingeCloud** and **CineStream** are more advanced multi-source systems. They are useful architectural references for source orchestration, caching, concurrency, link ranking, and extractor organization, but they are not drop-in replacements for a single-site Asia2TV scraper.
- The current Asia2TV implementation in this project has a confirmed playback-flow gap: it looks for iframe/video/source elements directly on the episode page, while the inspected Asia2tv 2 implementation first discovers a watch page and then enumerates the server list.
- Some repositories expose Kotlin source; others expose only compiled .cs3 packages and manifests. Where source was not available, this report deliberately limits conclusions to manifest metadata.

## Repository inventory and complete plugin lists

### 1. CS-AR

- Manifest: https://raw.githubusercontent.com/mo7AmMeD64/cs-ar/main/repo/plugins.json
- Repository: https://github.com/mo7AmMeD64/cs-ar
- Manifest entries: **36**
- Language profile: primarily Arabic, with some English/Hindi entries.

Plugins:
1. Shabakaty Cinemana
2. Cinema Box
3. MeowTV
4. قرمزي
5. AnimeWitcher
6. Cinema Plus
7. كرتون مدبلج
8. Cima Cloud
9. MovieBox
10. EgyDead
11. Anime3rb
12. Anime Phoenix
13. Top Cinema
14. ستارديما
15. Yacine TV
16. OhLIVE
17. VODU
18. أنمي سلاير
19. عرب سيد
20. Wecima
21. Oscar TV
22. FaselHD
23. MyCima
24. Aflaam
25. قصة عشق
26. Akwam
27. AlooyTv
28. Vio-La
29. Cee
30. StreamPlay
31. أنمي داي
32. أنمي رِفت (AnimeRift)
33. ويت أنمي (WitAnime)
34. DramaWorld
35. إيجي واتش
36. كراتين

**Source-level observations**

- The repository is modular: providers are kept in separate source directories with their own Gradle module/build files and plugin entry points.
- **Akwam**: updates its active domain from the final redirected response URL; supports multiple category rows; fetches seasons and episode lists; uses an episode page to discover a watch link, opens the watch page, and then resolves actual source elements. It also handles Arabic season names and numeric season/episode values.
- **TopCinema**: builds episode data containing separate watch and download routes. For watch pages it reads the player iframe and server list, performs the site's AJAX server request using server identifiers, collects returned iframe URLs, unwraps play URLs, and dispatches to a special extractor or CloudStream's loadExtractor. It uses dynamic request headers and a Cloudflare interceptor.
- **MyCima**: uses a smart request/domain layer; collects both watch servers and download links; unwraps encoded /go/ and govid-style links; resolves the resulting URLs concurrently through loadExtractor.
- These are valuable patterns for robust single-site providers: model the site's real navigation flow, preserve referers, enumerate all available servers, and keep extraction separate from catalog parsing.

Source references:
- Akwam: https://github.com/mo7AmMeD64/cs-ar/blob/main/Akwam/src/main/kotlin/com/akwam/Akwam.kt
- TopCinema: https://github.com/mo7AmMeD64/cs-ar/blob/main/Topcinema/src/main/kotlin/com/topcinema/topcinemaProvider.kt
- MyCima: https://github.com/mo7AmMeD64/cs-ar/blob/main/MyCimaProvider/src/main/kotlin/com/mycima/MyCimaProvider.kt

### 2. الوجهة العربية (Mehdi GM)

- Manifest: https://raw.githubusercontent.com/mehdigm4life/mehdigm-stream/main/plugins.json
- Repository: https://github.com/mehdigm4life/mehdigm-stream
- Manifest entries: **27**
- Language profile: Arabic.

Plugins:
1. Anime4Up
2. Animezid
3. FaselHD
4. Shahid4u
5. TukTukcima
6. CartoonAnime
7. Cartoony
8. CimaCloud
9. AnimeDay
10. StarDima
11. DramaWorld
12. AnimeSlayer
13. EgyDead
14. Egywatch
15. Cimawbas
16. TopCinema
17. WitAnime
18. Anime3rb
19. AnimeBlkom
20. AnimeRift
21. Animerco
22. ShoofLive
23. CimaNow
24. TimeMovies
25. MySeed
26. Anime Witcher
27. ShahiidAnime

**Source-level observations**

- This repository exposes a substantial Kotlin source tree, with independent modules and tests for a number of providers.
- Some providers separate network policy, parsing, diagnostics, and extractor logic into different files rather than placing everything in one provider class.
- The manifest marks TukTukcima with status 3; the catalog should not be treated as though every entry has the same availability state.
- Useful as a source for maintainable provider structure, parser tests, and diagnostics. The source tree is particularly useful when a provider has a dedicated parser/network/extractor implementation.

Repository: https://github.com/mehdigm4life/mehdigm-stream

### 3. Cartoony Repo

- Manifest: https://raw.githubusercontent.com/med1245/cartoonyrepo/builds/plugins-df8a9bd5.json
- Repository: https://github.com/med1245/cartoonyrepo
- Manifest entries: **12**
- Language profile: Arabic.

Plugins:
1. ArabicToons
2. Carateen
3. Cartoony
4. ConanAraby
5. DriveM3UProvider
6. Egibest
7. FaselHDX
8. PGMED
9. QFilm
10. Shahid4u
11. StarDima
12. Topcima

**Observations**

- Focuses on Arabic cartoon/anime and general Arabic streaming sources, with a personal M3U library provider also present.
- The manifest is a compact, provider-focused catalog. The list itself does not expose enough implementation detail to conclude how each provider resolves playback.

Repository: https://github.com/med1245/cartoonyrepo

### 4. 3rabi عربي

- Manifest: https://raw.githubusercontent.com/Abodabodd/re-3arabi/refs/heads/builds/plugins.json
- Repository: https://github.com/Abodabodd/re-3arabi
- Manifest entries: **46**
- Language profile: almost entirely Arabic.

Plugins:
1. 3isk
2. 5TV
3. Aflaam
4. Asia2tv 2
5. Akwam
6. Alooytv
7. Anime3rb
8. Anime-Phoenix
9. Anime4up
10. Animerco
11. AnimeRift
12. AnimeWitcher
13. Brstej
14. Carateen
15. Cee
16. CimaClub
17. Cimalight
18. Cimatn
19. Shabakaty Cinemana
20. Dima toon
21. EgyWatch
22. Egydead
23. Elif
24. Eshek
25. Faselhd
26. Krmzy
27. LarozaTv
28. LodyNet
29. Mycima
30. OscarTv
31. Extension Rating
32. FullMatchShows
33. Shahid4u
34. Shahidwbas
35. Syrialive
36. TopCinema
37. Tuktukcima
38. TuniflexBlog
39. Tuniflix
40. TVgarden(Famelack)
41. VIU
42. Vodu
43. WeCima
44. Witanime
45. Yacintv
46. YouTube

Manifest status notes: Cimatn, OscarTv, and Extension Rating are listed with status 0. Treat these as non-standard/inactive entries unless a later manifest confirms otherwise.

**Critical source-level finding — Asia2tv 2**

Source:
https://github.com/Abodabodd/re-3arabi/blob/main/Aia2tv%202/src/main/kotlin/com/asia2tv/Asia2tv.kt

The inspected source uses this playback chain:

1. If CloudStream passes an episode URL, it opens that episode page.
2. It looks for the current episode/watch control (div.loop-episode a.current) or the a.watch_player link.
3. It resolves that link and opens the resulting watch page.
4. It reads the server entries from ul.server-list-menu li.
5. It takes each server's data-server value and tries the server independently.
6. It calls loadExtractor with the watch page as referer.
7. It also has a manual fallback path for certain publicly returned server-page responses and recognized media URLs.

This is the most directly relevant reference for the playback defect in our Asia2TV provider. Our current implementation only inspects iframe/video/source elements on the episode page. It does not perform the intermediate watch-page lookup and does not parse the server list. Therefore it can correctly show the series and episode metadata yet return no playable links.

Important domain difference:
- The inspected Asia2tv 2 source declares https://ww1.asia2tv.pw.
- Our current provider declares https://www.asia2tv.com.

Do not transplant selectors or hard-code the old domain without checking the current live site and redirect behavior. The correct repair is to reproduce the verified navigation flow against the currently working domain and its current page structure.

### 5. عبدالرحمن حماد / MegaRepo

- Manifest: https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/plugins.json
- Repository: https://github.com/self-similarity/MegaRepo
- Manifest entries: **1**

Plugins:
1. MegaProvider

**Observations**

- This is a very small catalog compared with the multi-provider repositories.
- Its manifest description identifies it as a repository aggregator. The manifest alone does not establish the internal source-resolution strategy.

### 6. Ayu CloudStream Games

- Manifest: https://raw.githubusercontent.com/errorcode26/Ayu-CloudStream-Games/builds/plugins.json
- Repository: https://github.com/errorcode26/Ayu-CloudStream-Games
- Manifest entries: **21**

Plugins:
1. AriaOfSorrow
2. AvatarAirbender
3. Castlevania
4. Contra
5. DesertStrike
6. Doom
7. FlappyBird
8. Game2048
9. JackieChan
10. LittleMermaid
11. MedalOfHonor
12. MetalSlugAdvance
13. MinishCap
14. OnePiece
15. Pokemon
16. PrinceOfPersia
17. SeriousSam
18. SuperMario
19. TekkenAdvance
20. TombRaider
21. Zelda

**Observations**

- This repository is not a movie/series scraper catalog. It provides interactive retro-game and homebrew runtime extensions.
- Its architectural concerns are different from our Asia2TV work and it should be kept as a separate category in any future catalog tooling.

### 7. FLUMMOX Repo

- Manifest: https://raw.githubusercontent.com/FlummoxGamer/FLUMMOX-Repo/builds/plugins.json
- Repository: https://github.com/FlummoxGamer/FLUMMOX-Repo
- Manifest entries: **2**

Plugins:
1. BingeCloud
2. Otakutsu

**Source-level observations — BingeCloud**

Source files:
- https://github.com/FlummoxGamer/FLUMMOX-Repo/blob/main/BingeCloud/src/main/java/com/flummox/bingecloud/BingeCloudProvider.kt
- https://github.com/FlummoxGamer/FLUMMOX-Repo/blob/main/BingeCloud/src/main/java/com/flummox/bingecloud/StreamScrapers.kt
- https://github.com/FlummoxGamer/FLUMMOX-Repo/blob/main/BingeCloud/src/main/java/com/flummox/bingecloud/LinkScore.kt
- https://github.com/FlummoxGamer/FLUMMOX-Repo/blob/main/BingeCloud/src/main/java/com/flummox/bingecloud/HostHealth.kt

BingeCloud is not just a scraper for one website. It is a metadata-driven, multi-source resolver:

- It creates a structured StreamQuery containing title, year, content type, IDs, season, and episode.
- It gathers candidate mirrors from several independently implemented sources.
- Each source task has a bounded timeout; one slow provider should not hold the whole source collection indefinitely.
- It uses coroutine concurrency controls, including a global semaphore and per-host semaphores during link resolution.
- It caches mirror results and can prefetch likely episode links.
- LinkScore ranks candidate links using URL type, source, quality, and host health. The score is used to sort/label; it is not proof that a link will play.
- HostHealth records successful and failed hosts persistently and influences later ranking.
- Extractors are separated into dedicated classes and custom host handlers.
- Settings allow users to select sources and quality/concurrency preferences.

This is a strong architecture reference for future multi-provider work, but it is much larger in scope than the Asia2TV single-site fix. We should borrow the bounded concurrency, per-source isolation, cache discipline, deduplication, and diagnostics—not copy its entire metadata or scraping system.

### 8. Vietnamese Extension

- Manifest: https://gitlab.com/tearrs/cloudstream-vietnamese/-/raw/main/plugins.json
- Repository: https://gitlab.com/tearrs/cloudstream-vietnamese
- Manifest entries: **7**

Plugins:
1. Cross-Device Sync
2. FshareProvider
3. IPTVProvider
4. MonPlayerProvider
5. ViStreamProvider
6. XtreamIPTVProvider
7. StremioProvider

**ViStreamProvider manifest description**

- Name: ViStreamProvider
- Version in inspected manifest: 35
- Description: download FullHD, 2K, 4K from torrent and cloud driver.
- The GitLab repository tree inspected here exposes compiled .cs3 packages and manifest files, not Kotlin source. Therefore its internal extraction and torrent/cloud-driver implementation was not source-audited for this report.

### 9. CNC Repo (All Language)

- Manifest: https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/builds/plugins.json
- Repository: https://github.com/NivinCNC/CNCVerse-Cloud-Stream-Extension
- Manifest entries: **47**
- Language profile: multilingual.

Plugins:
1. AniKoto
2. AnimeSuge
3. BilibiliProvider
4. CastleTvProvider
5. CineDozeProvider
6. CineTvProvider
7. CineVoodProvider
8. ClownIPTVProvider
9. CNC Verse
10. CNC Verse Mobile
11. CricifyProvider
12. DaddyLiveProvider
13. DesiSerialsProvider
14. DoFlixProvider
15. EasyPlayProvider
16. EinthusanProvider
17. GoldenAudiobook
18. HDOProvider
19. HDrezkaProvider
20. JioTVPlusProvider
21. LibriVoxAudiobook
22. LivXowProvider
23. M3UPlaylistPlayerProvider
24. MLSBDProvider
25. MovieBoxProvider
26. MovieBoxProviderIN
27. MovieLinkBDProvider
28. MoviePlusProvider
29. MoviezwapProvider
30. NTVProvider
31. PikashowProvider
32. PlayFyProvider
33. PlayZTVProvider
34. PPVProvider
35. RadioIndiaProvider
36. Rtally
37. SKTechProvider
38. SonyLIVProvider
39. SportzxProvider
40. StreamFlixProvider
41. SubscriptionManager
42. TamilDhoolProvider
43. Tamilian
44. TamilUltraProvider
45. VegaMoviesProvider
46. Watch32
47. XonProvider

Manifest status notes: BilibiliProvider is listed with status 3 and HDOProvider with status 0.

**Observations**

- This is a broad multi-language repository with movie/series providers plus IPTV, sports, audiobooks, radio, and playlist tools.
- MovieBoxProviderIN is present as a distinct entry from MovieBoxProvider.
- The inspected repository tree did not expose Kotlin source files, so this report only catalogs the published manifest entries and does not claim source-level knowledge of these providers.

### 10. Phisher Repo

- Manifest: https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/plugins.json
- Repository: https://github.com/phisher98/cloudstream-extensions-phisher
- Manifest entries: **93**
- Language profile: very broad multilingual catalog.

Plugins:
1. AllMovieLandProvider
2. Anichi
3. Anikage
4. AniKoto
5. Anilight
6. Animeav1
7. AnimeCloud
8. AnimeDekhoProvider
9. Animedubhindi
10. Animekhor
11. Animenosub
12. AnimePahe
13. Animesalt
14. Animexin
15. AniPm
16. AniSnatch
17. AniVortex
18. Aniworld
19. Anizone
20. BanglaPlex
21. Chikianimation
22. Cinefreak
23. Cinemacity
24. Coflix
25. Comix
26. Desicinemas
27. Donghuastream
28. DoraBash
29. DudeFilms
30. Fibwatch
31. Fivemovierulz
32. FourKHDHub
33. GoldenAudiobooks
34. Goojara
35. Gotaku
36. HDhub4u
37. Hdmovie2
38. HiAnime
39. Hindmoviez
40. IdlixProvider
41. IPTVPlayer
42. IStreamFlare
43. Jellyfin
44. Kartoons
45. Kickassanime
46. Kimera
47. KisskhProvider
48. Latanime
49. LayarKacaProvider
50. MassTamilanProvider
51. Megakino
52. Microtv
53. MovieBoxProvider
54. MovieNestBD
55. Movies4u
56. MoviesDrive
57. Moviesmod
58. MultiMoviesProvider
59. Netcinez
60. ObejrzyjTo
61. OHLI24
62. OnePace
63. OneTouchTV
64. Pencurimovie
65. Pinoymoviepedia
66. Piratexplay
67. Pmsm
68. PublicSportsIPTV
69. QuickIPTV
70. Reanime
71. RingZ
72. ShowBox
73. StreamPlay
74. StremioAddon
75. StremioX
76. SuperStream
77. Tamilblasters
78. TamilMV
79. ToonHub
80. Toonstream
81. ToonTales
82. Topcartoons
83. Topstreamfilm
84. TorraStream
85. UHDmoviesProvider
86. Ultima
87. VegaMovies
88. WatchParty
89. XDMovies
90. XonProvider
91. YTS
92. ZDKSerials
93. Zinkmovies

Manifest status note: Ultima is listed with status 2. The descriptions also identify setup-dependent providers: ShowBox and SuperStream mention account/cookie setup; StremioAddon and StremioX require user setup. These are manifest descriptions, not a guarantee that the service is reachable or usable in every app version.

**Observations**

- This is the largest catalog in the supplied set and spans anime, movies, TV, cartoons, live TV, torrent-related entries, audiobooks, and utility-like extensions.
- FourKHDHub and StreamPlay are both present. StreamPlay is a separate entry from the similarly named entries in CS-AR and other repositories.
- The inspected default repository tree did not expose Kotlin source files; source-level claims about these two providers are therefore not made here.

### 11. Megix Repo (Hindi & English)

- Manifest: https://raw.githubusercontent.com/SaurabhKaperwan/CSX/builds/CS.json
- Repository: https://github.com/SaurabhKaperwan/CSX
- Manifest entries: **5**

Plugins:
1. Bollyflix
2. CineStream
3. MoviesDrive
4. Moviesmod
5. VegaMovies

**Source-level observations — CineStream**

Source files:
- https://github.com/SaurabhKaperwan/CSX/blob/master/CineStream/src/main/kotlin/com/megix/CineStreamProvider.kt
- https://github.com/SaurabhKaperwan/CSX/blob/master/CineStream/src/main/kotlin/com/megix/CineStreamExtractors.kt
- https://github.com/SaurabhKaperwan/CSX/blob/master/CineStream/src/main/kotlin/com/megix/ProviderRegistry.kt

CineStream is a multi-provider orchestration system rather than a conventional scraper for one catalog website:

- Its loadLinks path builds a structured request containing title, metadata IDs, year, season, episode, and content flags.
- ProviderRegistry defines providers through ProviderDef entries, with separate standard and anime execution functions.
- The registry includes direct HTTP providers, anime-specific providers, Stremio/torrent sources, and subtitle providers.
- The execution layer selects providers according to the user's active provider order and runs them through a concurrency-limited dispatcher.
- Extractor implementations are centralized in a large dedicated extractor module.
- The approach separates provider configuration/ordering from the actual implementation of each source.

This is useful for a future multi-source engine or a unified source chooser. It is not a direct template for fixing a site-specific Asia2TV parser.

## Cross-repository comparison

| Repository / project | Main pattern | Best reusable lesson | Not a safe assumption |
|---|---|---|---|
| CS-AR | Modular site-specific providers | Episode/season parsing, dynamic domains, AJAX and server extraction | Every provider has the same page structure |
| Mehdi GM | Modular providers with dedicated helper/test files | Separation of parser, network, diagnostics, and extractor code | Manifest status 1 proves live playback |
| Cartoony | Arabic cartoon/anime focused catalog | Focused provider grouping | Manifest alone reveals extraction logic |
| 3rabi | Arabic providers with source code for Asia2tv 2 | Real watch-page and server-list navigation | Old .pw domain/selectors still match today's .com site |
| MegaRepo | Aggregator-style minimal catalog | Catalog aggregation | It is a single-site scraper |
| Ayu Games | Interactive game/runtime extensions | Keep non-video extensions categorized separately | Game extensions behave like movie providers |
| FLUMMOX | Metadata-driven multi-source streaming resolver | Per-source timeout, bounded concurrency, caching, host health, link scoring | A multi-source architecture should be copied into every small provider |
| Vietnamese | Utility, IPTV, Fshare, Stremio, ViStream | Recognize setup-dependent and account-dependent providers | Binary package metadata reveals source implementation |
| CNCVerse | Multilingual mixed media/tools catalog | Categorize media, live, sports, audio, playlist tools separately | Every manifest entry is a conventional movie scraper |
| Phisher | Large multilingual catalog | Broad source coverage and clear setup notes | Large catalog size guarantees reliability |
| Megix / CineStream | Registry-driven multi-provider engine | Provider registry, ordering, source-specific handlers, limited concurrency | A meta-resolver is interchangeable with a site scraper |

## Detailed diagnosis: why our Asia2TV content currently fails

The current project implementation is in:
https://github.com/elhaoy8474-png/TestPlugins/blob/feature/asia2tv-playback-reliability/Asia2TV/src/main/kotlin/com/asian/sources/Asia2TVProviderV2.kt

Its current loadLinks path:
- accepts an episode or movie URL;
- fetches that same URL;
- rejects login/premium pages;
- searches the fetched page for iframe[src], video[src], or video source[src];
- passes discovered targets to loadExtractor.

The inspected Asia2tv 2 source follows a different route:
- episode page → watch button/current episode link → watch page → server list → each server's data-server URL → extractor.

That mismatch explains the observed symptom: catalog/search/details/episodes can work, but playback returns no source because the provider never reaches the actual server list.

### Required repair design for Asia2TV

1. **Verify the current host first.** Fetch the current series, episode, and watch pages through the same public route the app uses. Record final response URLs and redirects. Do not assume the reference repository's old domain is still current.
2. **Keep catalog parsing separate from playback parsing.** Do not change search/series parsing just to patch link extraction.
3. **Resolve the watch page.** On an episode page, inspect the actual current watch controls and resolve relative URLs against the final episode URL.
4. **Parse every visible server entry.** Extract server URLs from the actual current server-list structure. Do not rely on a single iframe selector.
5. **Preserve request context.** Use the actual episode/watch page as referer where required. Add site headers only when confirmed necessary.
6. **Resolve servers independently.** One dead or malformed server must not prevent trying the remaining public servers.
7. **Use CloudStream extractors first.** Route public embed URLs through loadExtractor. Add a custom extractor only for a publicly accessible host whose behavior is confirmed and whose integration is required.
8. **Use bounded concurrency and deduplication.** Limit simultaneous server resolutions, deduplicate emitted links by normalized URL, and avoid unbounded fan-out.
9. **Return an honest result.** Return true only if at least one playable link was emitted; do not report success merely because the watch page loaded.
10. **Add fixture-based parser tests.** Cover a normal watch page, multiple servers, relative URLs, missing server list, redirects, empty pages, and malformed entries.
11. **Do not bypass account/VIP/DRM/CAPTCHA controls.** If a source is genuinely gated, report that state rather than attempting to defeat it.
12. **Do not copy brittle code blindly.** The reference contains manual JavaScript unpacking and direct media probing. Those techniques should only be used if the current public response demonstrably requires them; a guessed or over-generalized regex is not a reliable playback implementation.

## Engineering rules to carry forward

- Keep each provider isolated in its own module.
- Keep parsing functions pure where possible and test them with HTML fixtures.
- Separate page discovery from server resolution and from extractor-specific logic.
- Store the actual final page URL after redirects; use it to resolve relative URLs and construct referers.
- Use a per-source/per-server timeout and bounded concurrency.
- Preserve cancellation; do not swallow CancellationException.
- Deduplicate links safely when multiple concurrent servers emit the same URL.
- Cache only where the cache key includes the content identity and relevant episode/season fields. Give domain caches and resolved-link caches explicit TTLs.
- Log which phase failed: episode page, watch URL discovery, watch page, server list, server response, extractor, or media playback.
- Distinguish HTTP 200 from a playable media stream. A server page returning 200 is not proof that the final link plays.
- Keep account credentials, cookies, and private tokens out of source code and public manifests.

## Evidence limitations

- Repository manifests were read directly from the supplied public JSON endpoints on 2026-12-04.
- Kotlin source was inspected for the named CS-AR providers, 3rabi Asia2tv 2, FLUMMOX BingeCloud, and Megix CineStream.
- The inspected Vietnamese GitLab tree exposes compiled .cs3 files but not Kotlin source.
- The inspected CNCVerse and Phisher default repository trees did not expose Kotlin source files. Their plugin lists and manifest metadata were inspected, but their internal implementation was not audited.
- No plugin was installed or playback-tested inside the user's CloudStream app as part of this repository analysis. A manifest entry, successful download, or HTTP response is not equivalent to a verified in-app playback test.

## Future update checklist

When this reference is reused:
- Re-fetch each repo manifest; do not rely on the counts or versions in this snapshot.
- Reconcile duplicate internalName values across repositories before selecting a reference implementation.
- Prefer source code over compiled .cs3 metadata when comparing implementation details.
- Record the exact source branch and commit SHA for any code borrowed as a technical reference.
- Re-test the current target website's page structure before updating a provider.
- Update this file whenever a new repository or meaningful source-level finding is added.
