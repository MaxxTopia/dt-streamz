# Working checkpoint: YouTube, Black Clover, private search, and Twitch follow-up

Date: 2026-12-31
Repository: `C:\Users\Diggy\Documents\Codex\2026-12-29\on\work\viewmaxxing-apk-task`
Base: `origin/main` at `3c70586` (v0.4.135 live-verification note)
Branch: `codex/v0.4.134-youtube-blackclover`

## v0.4.135 Twitch usage follow-up

- The isolated worktree now adds a browse-first pinned-channel path: selecting
  a pinned card opens that channel's past-broadcast section and brings it into
  view; `Watch live` remains an explicit action in the archive header.
- The Twitch tab now renders unfinished local VOD progress in a `Continue
  watching` row. Selecting a row reuses the existing channel-bound native HLS
  resolver and resume position.
- Older-page failures preserve the already-loaded archive and offer
  `Retry older broadcasts`; repeated cursors stop pagination instead of
  refetching the same page forever. Card channel/date metadata is ellipsized.
- `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`,
  `:app:assembleRelease`, and `git diff --check` passed before the version bump.
- Release commit `3c70586` is tagged `v0.4.135` and pushed to `main`. GitHub
  Actions run `53127380095` succeeded and the hosted release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.135`. The hosted
  `dt-streamz.apk` asset is 13,262,286 bytes with digest
  `sha256:1e4abf69d7e935b2440a103514a33ada565f9651c071ae8634f3083283e1bdf0`.
  The updater endpoint `dtman-gif/dt-streamz/releases/latest` reports the same
  tag and asset; release, asset, and updater API canaries returned HTTP 200.
- The hosted APK was inspected as package `com.dt.streamz`, versionCode 149,
  versionName 0.4.135. The physical VSeeBox and real remote remain
  unverified. The next gate is the box path: pinned channel -> archive -> VOD
  -> seek/back -> Continue watching -> Watch live.

## Scope and acceptance

- The last YouTube grid row must scroll far enough that its title, subtitle, and
  published label are visible when the card is focused.
- Recommended videos must use the existing YouTube-only watch/search profile,
  while avoiding the over-aggressive same-topic filter that can turn a user's
  preferred category into unrelated filler.
- When a YouTube video ends, the next item must be selected through the parent
  playable-source resolver so an unavailable related ID does not look like an
  autoplay stop.
- The paused-learning private search shelf may gain additional adult-themed
  movie/show title phrases, but explicit `xxx` entries must be admitted only
  after the current provider route proves playback. The current probe rejected
  every explicit candidate, so the private `xxx` index is intentionally empty
  and cannot expose dead cards.
- Black Clover Season 2 must still list the current 13-episode season when the
  AniList details request is unavailable. Episode 11 English Dub must not be
  fabricated: the current provider check has Sub available and no verified Dub,
  while the current dub schedule places Episode 11 on 2027-01-02.
- Twitch must search channels, open live channels, load any selected channel's
  past broadcasts, page older VODs, and play a selected VOD through native HLS.
  Twitch directory search currently returns an integrity challenge for a
  native client, so exact-login lookup is the reliable fallback. The current
  VOD token and Usher manifest probe passed for `aussieantics` VOD `2973274165`.
- Build, tests, release APK, GitHub release, and updater metadata must be
  verified. Physical Android TV playback and visual acceptance remain a
  user/device gate unless a real box is available during this session.

## Decisions and evidence

- The grid's focusable child is the thumbnail `Surface`, not the full card;
  add `BringIntoViewRequester` to the card so D-pad focus requests the complete
  metadata block into the lazy-grid viewport.
- The player currently queues the first related ID in-place. Route autoplay
  through `DtApp.playYouTubeRelated`, which probes several related IDs and
  replaces the player only with a route that has a playable source. Add a
  JavaScript interface fallback for the end signal because a custom-scheme
  navigation is not reliable on every Android WebView build.
- Keep the current search-only policy and add only clearly adult-themed
  non-minor movie/TV title phrases; verify tests keep them out of browse.

## Files expected to change

- `app/src/main/kotlin/com/dt/streamz/ui/youtube/YouTubeTabScreen.kt`
- `app/src/main/kotlin/com/dt/streamz/scraper/youtube/YouTubeRecommendationDiversity.kt`
- `app/src/main/kotlin/com/dt/streamz/scraper/youtube/YouTubeProvider.kt`
- `app/src/main/kotlin/com/dt/streamz/ui/webplayer/WebPlayerScreen.kt`
- `app/src/main/kotlin/com/dt/streamz/ui/DtApp.kt`
- `app/src/main/kotlin/com/dt/streamz/data/CatalogVisibility.kt`
- `app/src/test/kotlin/com/dt/streamz/data/CatalogVisibilityTest.kt`
- `app/src/test/kotlin/com/dt/streamz/scraper/youtube/YouTubeRecommendationDiversityTest.kt`
- `app/src/main/kotlin/com/dt/streamz/scraper/anilist/AniListProvider.kt`
- `app/src/main/kotlin/com/dt/streamz/twitch/TwitchStreamResolver.kt`
- `app/src/main/kotlin/com/dt/streamz/ui/twitch/TwitchScreen.kt`
- `app/build.gradle.kts`
- `RESILIENCE.md`

## Current user/device gate

No physical APKBox/VSeeBox acceptance has been performed in this session.
The v0.4.135 release is live; test on the box: focus the last recommendation
row; confirm title/date visibility; finish a short YouTube video and confirm
the next playable video starts; search `xxx` while learning is paused and
confirm no unverified explicit cards appear; and open Black Clover Season 2
Episode 11 to confirm the episode is listed and the picker truthfully reports
Sub available/Dub unavailable until the upstream dub source is released. Also
search an exact Twitch login, select the channel, open a past broadcast, seek
briefly, return, load older broadcasts, and confirm the card metadata remains
visible as focus moves. For the new Twitch path, select a pinned channel and
confirm it browses the archive, open a VOD, return to the tab, resume it from
Continue watching, and use the explicit Watch live action.

## Live release state

- Release commit `3c70586` is tagged `v0.4.135` and pushed to `main`.
- GitHub Actions run `53127380095` succeeded. The hosted release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.135`; its
  `dt-streamz.apk` asset is 13,262,286 bytes with digest
  `sha256:1e4abf69d7e935b2440a103514a33ada565f9651c071ae8634f3083283e1bdf0`.
- The `dtman-gif/dt-streamz/releases/latest` updater metadata reports
  `v0.4.135` and the same asset. Release, asset, and updater API canaries
  returned HTTP 200 with expected content types. Hosted package inspection
  reports `com.dt.streamz`, versionCode 149, versionName 0.4.135.
- The hosted release is verified; physical Android TV/D-pad/decoder/network
  acceptance is still outstanding. Twitch's first-page VOD route is verified,
  but a second-page archive request hit a Twitch integrity challenge, so full
  long-archive acceptance remains outstanding.
- The private explicit `xxx` index remains empty because no candidate passed
  the live playback admission probes. This is intentional and preserves the
  user's rule that titles without playback must not be added.
