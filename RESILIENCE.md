# Viewmaxxing VSeeBox resilience

This is the recovery and release boundary for the Android TV/VSeeBox player.
The emulator and source build cannot substitute for playback on the physical
box, its DNS, and its network.

## v0.4.135 Twitch TV usage follow-up (2027-01-01, live)

- Scope: make the Twitch tab faster to use with a TV remote when browsing
  channels, returning to unfinished VODs, and paging through a long archive.
- Pinned channel cards now select that channel's archive and bring the archive
  section into view. The archive header keeps the explicit `Watch live` action,
  so the remote has a predictable browse-first path instead of making a pinned
  card jump straight into playback.
- Twitch now shows a local `Continue watching` row from the existing VOD
  progress store. Selecting a row reconstructs the same channel-bound VOD
  identity and uses the existing native HLS/resume route; no viewing history is
  sent off the device.
- If a later archive page fails, the already-loaded broadcasts stay visible and
  `Retry older broadcasts` repeats that page. A repeated upstream cursor stops
  pagination rather than offering an infinite button for the same page. Channel
  and date metadata are single-line ellipsized so it cannot push the card's
  bottom edge out of view.
- Local verification before release: `:app:testDebugUnitTest`,
  `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease`, and
  `git diff --check` pass. No Android device or emulator is connected, so the
  physical D-pad, archive scroll, VOD resume, seek, decoder, and long-session
  checks remain Diggy's device gate.
- Release state: commit `3c70586` is tagged `v0.4.135` and pushed to `main`.
  GitHub Actions run `53127380095` completed successfully and uploaded the
  signed release asset. The non-draft, non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.135`. Its hosted
  `dt-streamz.apk` asset is 13,262,286 bytes with digest
  `sha256:1e4abf69d7e935b2440a103514a33ada565f9651c071ae8634f3083283e1bdf0`.
  The exact updater endpoint `dtman-gif/dt-streamz/releases/latest` reports
  v0.4.135 and the same asset; the release page, APK asset, and updater API
  returned HTTP 200 with the expected content types. The hosted APK package
  inspection reports `com.dt.streamz`, versionCode 149, and versionName
  0.4.135.
- Device boundary: no Android emulator or physical VSeeBox is connected in
  this session. The physical D-pad, archive scroll, VOD resume, seek, decoder,
  network, and long-session checks remain Diggy's device gate.

## v0.4.134 YouTube, Twitch, and private-search boundary (2027-01-01, live)

- Scope: repair the YouTube recommendation viewport and autoplay path, improve
  recommendation diversity, keep Black Clover Season 2 episode identity honest,
  make Twitch channel/archive navigation usable with a TV remote, and keep the
  private `xxx` shelf fail-closed for titles without verified playback.
- YouTube: the focused recommendation card now requests its complete metadata
  block into view, watched-interest queries are compacted and diversified, and
  end-of-video autoplay asks the parent resolver to probe several related IDs
  before replacing the player with a route that has sources.
- Twitch: the native HLS VOD route was retained and verified against a current
  token plus HTTP-200 HLS manifest. If Twitch's public `searchFor` field returns
  an integrity challenge, an exact login or `twitch.tv/name` falls back to the
  ordinary `user` query. Archive pagination uses the last edge cursor when
  Twitch returns a blank `pageInfo.endCursor`; focused cards bring the title,
  date, and duration into the visible TV viewport.
- Private catalog boundary: the explicit parody candidates are not indexed in
  the private `xxx` fan-out because the current VidSrc/KeepFast/VidNest probes
  did not produce a verified playable route. No synthetic URL or dead explicit
  card was shipped. Existing search-only presentation filtering remains out of
  browse, For You, and recommendations.
- Black Clover: the current AniList identity fallback lists Season 2 episodes
  1-13. The current provider check returns a playable Sub route for episode 11
  and no verified English Dub route; the app does not fabricate or label a dub
  source as available.
- Local verification: `:app:testDebugUnitTest`, `:app:lintDebug`, exact
  `:app:assembleDebug :app:assembleRelease`, `git diff --check`, release APK
  package/version inspection, and v2 APK signing verification passed. The
  release APK is package `com.dt.streamz`, versionCode 148, versionName
  0.4.134, SHA-256
  `0e90449448d2eea6d90719b3c8f7010dc8f0396062107c813ea82c60d71fc746`.
- Live provider probes: Twitch VOD `2973274165` for `aussieantics` returned a
  playback token and HTTP 200 HLS manifest; the channel archive returned 12
  VODs and a usable last-edge cursor. Twitch directory search returned an
  integrity challenge, while the exact-login `user` query returned the channel.
- Release state: versionCode 148/versionName 0.4.134 is committed as
  `c742959`, tagged `v0.4.134`, and pushed to `main`. GitHub Actions run
  `53123000705` completed successfully and uploaded the signed release asset.
  The non-draft, non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.134`. Its hosted
  `dt-streamz.apk` asset is 13,262,286 bytes with digest
  `sha256:41111b5d000457e67dfaa0c87091dad9833aaa2c1cf207c300a8c44bc65edb1b`.
  The exact updater endpoint `dtman-gif/dt-streamz/releases/latest` returned
  v0.4.134 and the same APK asset; the release page, asset, and updater API
  returned HTTP 200 with the expected content types.
- Device boundary: no Android emulator or physical VSeeBox is connected in
  this session. The box still owns final D-pad viewport, decoder, network,
  sustained YouTube autoplay, Twitch seek, and long-archive acceptance.
- Best next move: install the live `v0.4.134` APK on the physical box and run
  the acceptance checklist in
  `CONTINUITY-2026-12-31-youtube-blackclover-followup.md`.

## v0.4.133 TV viewport boundary repair (2026-12-29, live)

- Scope: fix the YouTube recommendation grid's last-row clipping on Android TV
  without changing recommendation ranking, autoplay, or provider policy.
- Layout repair: `TabsDestination` now gives the selected tab only the exact
  remaining height below the tab strip through a weighted viewport container.
  The YouTube grid keeps 96dp of bottom breathing room so the final focused
  card can scroll its title, uploader, and published-date metadata completely
  above the TV edge. The earlier grid-only inset could not compensate for the
  parent measuring the tab content at full-window height.
- Provider behavior: Doomsday remains fail-closed as `SOURCE PENDING` because
  the approved route still has not returned a verified full-length HLS/segment
  source. No unauthorized copy or provider/DRM bypass was added.
- Anime Dub behavior: AniList supplies episode identity and the approved
  VidNest/MegaVid resolver supplies only probed playable sources. The short
  Binge stream cache expires after five minutes; after expiry or an episode
  reopen/refresh, a newly healthy upstream English Dub is picked up
  automatically. A resolver/API route change would still require a new app
  release. Black Clover episodes 11-13 currently open Sub in this build when
  the upstream route does not return a verified Dub; this is not a hardcoded
  omission in the APK.
- Verification: `:app:testDebugUnitTest`, `:app:compileDebugKotlin`,
  `:app:lintDebug`, exact `:app:assembleDebug :app:assembleRelease`,
  `git diff --check`, APK package/version inspection, release-signature
  verification, and ASCII-safe shipped-script checks passed. GitHub Actions
  run `52757672399` completed successfully and uploaded the signed release
  asset.
- Release state: versionCode 147/versionName 0.4.133 is committed as
  `90b327c`, tagged `v0.4.133`, and pushed to `main`. The non-draft,
  non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.133`. Its hosted
  `dt-streamz.apk` asset is 13,245,902 bytes with digest
  `sha256:e8f7c4d98af13f148978fcaa3fc6c2f4d88f6ed1a082e10a2221fe9691ad43fa`.
  The exact updater endpoint `dtman-gif/dt-streamz/releases/latest` returned
  v0.4.133 and the same APK asset. The release page returned HTTP 200.
- Device boundary: no Android emulator or physical VSeeBox is connected in
  this session. The box still owns the final D-pad scroll, bottom-metadata,
  network, decoder, and sustained playback acceptance.
- Best next move: install v0.4.133 on the box, confirm the bottom YouTube row
  with the remote, then recheck Doomsday and Black Clover after the approved
  route has a healthy response.

| Risk | Signal | Immediate response | Durable safeguard |
| --- | --- | --- | --- |
| EVERYONE: a provider changes, rate-limits, or goes down | The WebView has no player controls, remains on a loader, or cannot obtain a duration | Retry the next ordered mirror; keep the title unavailable rather than opening an arbitrary site | Keep the provider list short, current, and manually reviewed; preserve the learned dead-host registry |
| EVERYONE: a provider injects a popup, ad redirect, or second window | A new Android window is requested, a known ad host is seen, or navigation leaves the player | Block the request and return to the in-app player | Multiple windows are disabled, `window.open` is neutralized, and host blocking remains enabled |
| EVERYONE: catalog identity or artwork drifts | A poster is missing, the resolved title differs, or season totals disagree with episodes | Do not ship the affected entry; repair the canonical ID/art mapping | Keep a catalog audit in the release gate and derive displayed counts from actual seasons |
| EVERYONE: a saved audio choice hides English Dub | Anime opens straight into Japanese audio with no visible language choice | Return to the audio picker and choose English Dub when the provider exposes it | Never let a global Sub/Dub preference bypass the picker; show English Dub first and keep titles without an upstream dub honest |
| Box-only: DNS or network filtering blocks all mirrors | All provider hosts fail with name-resolution or connection errors | Check the box network/Private DNS and retry; this requires the owner of the box | Keep this separate from app failures so a network outage is not misdiagnosed as catalog damage |
| Box-only: a long session expires a provider token | Playback starts, then buffers or loses the stream after an extended period | Retry the next mirror; record the title and elapsed time | Keep late playback acceptance from being broken by unrelated page filtering; add a targeted repair if field evidence recurs |
| Release drift or stale APK | Version/tag, build output, or installed app does not match the reviewed source | Stop distribution and rebuild from the reviewed tree | Run assemble, lint, and a human VSeeBox smoke test before any release decision |

## Provider order

Movie and TV playback now try the first-party APKBox/VidNest native resolver
first. It uses the reviewed provider order and admits a route only after the
relay returns an HLS playlist and a real TS/fMP4 segment. VidLink and VidSrc
remain bounded page fallbacks for routes the native resolver cannot admit; the
app's learned server score still orders equivalent fallbacks after the native
route. A real box test is required before treating any provider as permanently
healthy.

## Release boundary

The physical VSeeBox smoke test remains user-owned: open a movie, a series
episode, and an anime episode; confirm controls and duration; wait long enough
to catch buffering; and confirm no popup or external window appears.

## v0.4.132 YouTube mirror verification recovery (2026-12-29, release candidate)

- Scope: recover YouTube playback when a public mirror returns an HTTP-200
  verification page or an empty Piped envelope instead of media. This is a
  provider/recovery fix; it does not solve CAPTCHA, collect credentials, or
  bypass YouTube's anti-bot controls.
- Piped recovery: `/streams/{id}` responses are now accepted only when they
  contain a live HLS/DASH manifest, a muxed playable track, or paired video and
  audio tracks. The session pin is cleared when a pinned host becomes unusable,
  and the reviewed public pool is limited to the two hosts that returned usable
  media during the 2026-12-29 probe. Public instances remain volatile and need
  periodic re-probing rather than being treated as permanent infrastructure.
- WebView recovery: YouTube and YouTube-nocookie bot-wall language is detected
  separately from generic ad gates, including delayed page rendering checks at
  1.2s and 3.5s. A verification failure is reported as a source failure and
  does not mark `youtube.com` permanently dead for the session.
- Verification: `:app:testDebugUnitTest`, `:app:lintDebug`, the exact
  `:app:assembleDebug :app:assembleRelease` command, `git diff --check`, APK
  package/version inspection, release signing verification, and ASCII-safe
  shipped-script checks passed. GitHub Actions run `52684457765` completed
  successfully and uploaded the signed release asset.
- Release state: versionCode 146/versionName 0.4.132 is committed as
  `ddd8724`, tagged `v0.4.132`, and pushed to `main`. The non-draft,
  non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.132`. Its
  hosted `dt-streamz.apk` asset is 13,245,902 bytes with digest
  `sha256:a86159ec7943e42f37c8ef81aea8596b140b6d4087966dbc0cb58fd0866a94ce`.
  The updater's `dtman-gif/dt-streamz/releases/latest` endpoint redirects to
  the same release and returned v0.4.132 with the APK asset.
- Device boundary: no physical VSeeBox is connected in this session. The box
  still owns the final D-pad, network, decoder, and sustained YouTube playback
  check after installation.
- Best next move: install v0.4.132 on the physical VSeeBox and test a normal
  YouTube video through end-to-next playback, the previously failing mirror,
  the bottom recommendation row with the remote, and the Anime/Movies/TV For
  You rows. Record whether the box receives a bot wall or a playable source;
  an upstream challenge can still require a later provider refresh.

## v0.4.131 YouTube TV layout, autoplay, and recommendation diversity (2026-12-29)

- YouTube TV layout: the recommendation/search grid now has a 56dp bottom
  content inset plus card breathing room, so the last row can scroll above the
  TV edge. Titles, uploader names, and published dates use ellipsis instead of
  drawing under the boundary; the existing four-column D-pad grid remains in
  place.
- YouTube autoplay: the hosted IFrame wrapper already requests autoplay. The
  native end handler now prefers rich related results, avoids duplicate end
  resolver launches, tries up to six playable candidates in parallel, and
  replaces the current player in place. If every candidate is unavailable, the
  player stays visible with a short message instead of returning to the tabs.
  Autoplay and the in-player Up Next rail now record title/poster metadata for
  the next recommendation refresh.
- YouTube recommendation quality: watched titles are a suppression context,
  not a search seed. A deterministic topic-token guard removes obvious
  same-story clones (for example, another creator covering the same named
  case) while explicit searches, generic category seeds, and different topics
  remain available. A small per-channel cap keeps the grid varied.
- For You: source wiring was checked for Anime, Movies, and TV. Each tab passes
  a kind-specific `recommenderFor` loader into the existing vertically
  scrollable `HomeScreen`; YouTube remains isolated on its own recommendation
  surface.
- Doomsday recheck: TMDb still resolves `Avengers: Doomsday` to `1003596`, but
  the current approved VidNest route returned `provider_rate_limited` (HTTP
  403) for the first providers and `provider_circuit_open` (HTTP 503) for the
  rest. No full-length HLS playlist/segment was returned, and no physical box
  was connected in this session. The existing `SOURCE PENDING`/duration guard
  stays in place; no unauthorized copy or DRM/provider bypass was added.
- Local verification before release: `:app:testDebugUnitTest`,
  `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease`, and
  `git diff --check` passed. Existing Kotlin/Java deprecation warnings remain.
- Release state: versionCode 145/versionName 0.4.131 is committed as
  `9dbf517`, tagged `v0.4.131`, and pushed to `main`. GitHub Actions run
  `52653064696` completed successfully, and the public GitHub Release is
  non-draft/non-prerelease at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.131`. Its hosted
  `dt-streamz.apk` asset is uploaded with digest
  `sha256:f0b6ca0401713a03f8f5539b1e06b555b7c34e688baaa3d748551d53f446c7ac`.
  Physical VSeeBox playback, D-pad scrolling, and long-session autoplay remain
  Diggy-owned acceptance gates because no box or emulator was connected during
  this session.
- Best next move: install v0.4.131 on the physical VSeeBox and
  verify the bottom YouTube row with the remote, one normal YouTube video
  ending into the next video, one unavailable related candidate, and the
  Anime/Movies/TV For You rows. Recheck Doomsday only after the approved route
  stops reporting rate limiting/circuit-open status.

## 2026-12-26 Doomsday catalog admission and preview guard (released v0.4.130)

- Scope: keep `Avengers: Doomsday` (2026) searchable without presenting a
  short preview as the full movie. TMDb reports a 152-minute runtime; the first
  reachable browser route reported only 15 minutes, the native route returned
  the shared provider-paused 503, and the second browser route ended at HTTP
  404.
- Change: carry known movie runtime metadata through `StreamSource`, native
  Media3, and WebView routes. A finite source is rejected when it is below the
  five-minute floor or below half of the known title runtime. The failure names
  the exact source duration and expected title duration, then preserves the
  bounded fallback and source picker. Unknown-duration embeds remain eligible.
- Change: add a small explicit availability note for this title. Search and
  browse cards show `SOURCE PENDING`; the details page explains that no
  full-length route has passed the current checks, and the action becomes
  `Check source` so the user can recheck later without a false playability
  promise. This is a catalog status note, not a playback allow/deny list.
- Verification: targeted duration and availability tests passed, followed by
  `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`,
  `:app:assembleRelease`, `git diff --check`, and the shipped-script ASCII
  scan. The final `0.4.130-debug` APK (versionCode 144) launched on the
  existing API-30 `Television_1080p` emulator. D-pad verification opened the
  exact result, showed the badge and pending note, activated `Check source`,
  rejected the 15:00 preview with the 2:32:00 explanation, opened the source
  picker, and returned with BACK. No provider popup was opened.
- Release state: versionCode 144/versionName 0.4.130 is committed as
  `f785427`, tagged `v0.4.130`, and pushed to `main`. GitHub Actions run
  `51997027934` completed successfully, and the public GitHub Release is
  non-draft/non-prerelease at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.130`. The hosted
  `dt-streamz.apk` is package `com.dt.streamz`, versionCode 144, versionName
  0.4.130, with SHA-256
  `e47fc492c909d500def7754096e9311dd7f29e7cae0f5823ca72156ad703e7e8`.
- The pre-existing root `build.gradle.kts` line-ending change remains
  untouched and unstaged; it is not part of v0.4.130.
- Known limitation: no current route returned a verified full-length source for
  this movie. A preview or HTTP 200 page shell is not playback proof. The
  emulator result does not establish physical VSeeBox DNS, provider
  availability on the user's network, remote feel, or sustained playback.
- Best next move: install v0.4.130 on the physical VSeeBox and recheck the
  title later if an authorized full-length source becomes available. Confirm
  that `SOURCE PENDING`, `Check source`, Choose server, Retry, and Back remain
  reachable with the real remote.

## v0.4.108 native APKBox playback checkpoint (2026-10-15)

- Root cause for the reported Avatar failure was provider-page playback: the
  VidLink route exposed no usable media within the bounded startup window and
  VidSrc handed WebView an anti-framing/provider-verification page. The app
  correctly failed closed, but had no native path using the existing APKBox
  resolver and relay.
- Added a native VidNest resolver for movie and TV routes. It calls the
  first-party `/api/vidnest` contract, uses the existing provider order and
  `/stream` relay, keeps source hosts allow-listed, follows HLS playlists, and
  probes the first segment before handing Media3 a source. Verification pages,
  X-Frame-Options stripping, CAPTCHA, and arbitrary mirror discovery remain
  excluded.
- The exact title `Avatar Aang: The Last Airbender` resolved to TMDb `980431`
  and was admitted through `catflix` on the API-30 TV emulator. Media3 rendered
  the Paramount+ intro and then later film frames; controls showed `00:36 / 1:40:15`
  with pause available. This is Android-emulator playback proof, not proof of
  the physical VSeeBox's DNS, remote, audio, or long-session behavior.
- Local release gate passed: `:app:lintDebug`, `:app:testDebugUnitTest`
  (no unit-test sources), `:app:assembleDebug`, `:app:assembleRelease`, and
  `git diff --check`. The unrelated telemetry, photos, `.wrangler/`, and
  `_emutest/` work remains outside the release commit.

## v0.4.110 Twitch and YouTube couch-first improvement checkpoint (2026-10-26, working tree)

- Scope: improve the two live/video tabs without adding account login or
  sending viewing history off the box.
- YouTube changes: native Piped/NewPipe resolution now keeps a short backup
  race and ranks a wrapped DASH source ahead of a progressive source when both
  arrive; a local Continue Watching shelf stores title, thumbnail, position,
  and duration; native and embed playback restore position and remove a row on
  clean completion; the shelf is D-pad safe and MENU removes a row.
- Twitch changes: pinned channels probe live state on entry, on demand, and
  every minute; live channels sort first; probe failure is shown as
  unavailable rather than falsely offline; channel and add cards use the same
  TV Surface and pointer path as the rest of the app.
- Verification: `:app:assembleDebug`, `:app:assembleRelease`,
  `:app:lintDebug`, `:app:testDebugUnitTest` (no unit-test sources), and
  `git diff --check` passed. Only the existing YouTube extractor and WebView
  deprecation warnings remain.
- Release state: this is an uncommitted working-tree improvement based on
  v0.4.110. No version bump, commit, tag, push, deployment, or publish was
  performed. Existing telemetry-worker, photos, `.wrangler/`, `_emutest/`, and
  recovery-file changes remain unrelated and untouched.
- Diggy-owned test: install the current release APK on the physical VSeeBox
  and test one pinned Twitch channel while live, one offline or unavailable
  channel, a YouTube video that is stopped and resumed, a native-to-backup
  YouTube start, D-pad navigation, BACK, MENU removal, and a longer session.
  Emulator/build proof does not establish physical-box playback, DNS, remote,
  or upstream Twitch/YouTube health.
- Best next move: run that physical-box smoke test. If one concrete failure
  remains, capture the title/channel and the player log before changing the
  provider path again.

## v0.4.110 discovery and archive follow-up (2026-10-26, working tree)

- For You: the recommendation loader now uses the user's learned terms across
  multiple provider buckets, interleaves those buckets so one provider cannot
  crowd out every other source, removes titles already in Continue Watching,
  and falls back to browse data when a profile is cold or search returns too
  little. The same behavior is reused by Home, Anime, Movies, and TV filters.
- Movies and TV: HomeScreen owns a five-minute refresh cycle plus a manual
  `Refresh picks` action. BrowseCache is invalidated before a refresh, and TMDb
  category rows rotate across pages 1-3 so a refresh can show different titles
  instead of repainting the same first page. Each row also rotates its display
  window for long-lived tabs.
- Twitch: the tab now searches public channels through Twitch GraphQL, shows
  the selected channel's newest archived broadcasts, and resolves a selected
  VOD through the existing PlaybackAccessToken boundary and Usher HLS. VODs
  intentionally use the normal player without live chat/live buffer tuning.
  Search, archive loading, live status, and VOD playback fail independently;
  an upstream empty/error response is not presented as a valid catalog.
- Verification after this follow-up: `:app:compileDebugKotlin`,
  `:app:lintDebug`, `:app:testDebugUnitTest` (NO-SOURCE),
  `:app:assembleDebug`, `:app:assembleRelease`, and `git diff --check` pass.
  Only the existing YouTube extractor and WebView deprecation warnings remain.
- Release state: still an uncommitted working tree based on v0.4.110. No
  version bump, commit, tag, push, deployment, or publish was performed.
  Unrelated telemetry, photos, `.wrangler/`, `_emutest/`, and recovery-file
  changes remain outside this app work and were not staged.
- Diggy-owned test: install the current release APK on the physical VSeeBox.
  On Home/Movies, use `Refresh picks` and confirm rows change; leave a tab open
  for five minutes and confirm it refreshes. In Twitch, search a known channel,
  select it, open a past broadcast, then open a live channel and exercise the
  remote. Capture the channel/title and player log for any failure.
- Best next move: run that physical-box smoke test. The current source/build
  proof does not establish box DNS, remote focus, provider availability, or
  sustained VOD playback.

## v0.4.104 playback, YouTube discovery, and TV layout checkpoint (2026-08-19)

- The new box report narrowed the Adventure Time and Soulm8te loader to two
  independent failure modes: some VidLink routes returned a player shell with
  no usable source, while the old WebPlayer watchdog returned on
  `video-pending` and the Start action had no bounded post-start confirmation.
  VidFast TLS failure and VidSrc verification gates remain upstream failures;
  no guessed or gate-bypassing route was added.
- WebPlayer now treats cross-origin and pending-media shells as a bounded
  startup state, attempts visible play/start controls and the media element,
  then either confirms playback or advances the ordered mirror chain with a
  clear failure. The focused D-pad Start action remains available, but it can
  no longer leave the box on an infinite loading circle.
- YouTube native resolution now races Piped and NewPipe extraction, accepts the
  first usable result, and keeps a short session cache. A result is guarded
  against duplicate taps while it opens, with an `Opening...` state. Cards now
  show upload age, a red `LIVE` badge and aura for confirmed live streams, and
  a compact age label for past live streams and ordinary videos. Missing
  YouTube thumbnails fall back to the standard image host.
- Genre headings now live in a single vertical list above their horizontal
  rows, avoiding the clipped top labels caused by nested vertical scrolling.
  Poster failures now leave a title gradient fallback instead of a blank card,
  and For You removes already-watched items before filling the row.
- Local verification passed `:app:assembleDebug`, `:app:assembleRelease`,
  `:app:lintDebug`, `:app:testDebugUnitTest` (no unit-test sources), and
  `git diff --check`. On the API-30 TV emulator, Adventure Time reached the
  VidLink player with a visible Play control and 11:17 duration; YouTube
  recommendations and search displayed age labels; a Lofi Girl search showed
  the red `LIVE` badge/aura; and Genre/Action headings were fully visible.
  These checks do not replace the physical VSeeBox smoke test, and the
  uploaded telemetry was from app version 0.4.102 rather than this build.
- Release: v0.4.104 / versionCode 118 was committed as `3fcdc8c`, tagged,
  pushed, and published by GitHub Actions run `32334155460`. The non-draft,
  non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.104`; its
  `dt-streamz.apk` asset is 13,081,796 bytes with hosted SHA-256
  `71492d8af8c32de9506b761cf7476309bf09576d026937068d5ba6faac8eee81`.
  The hosted APK reports package `com.dt.streamz`, version `0.4.104`,
  versionCode `118`, and the expected
  `CN=DT Streamz, O=Personal, L=Local, C=US` signing certificate. The old
  updater API route returned HTTP 200 with `v0.4.104`, and the APK URL
  returned HTTP 200 with Android package content type.
- Diggy-owned next test: install v0.4.104 on the physical VSeeBox and retry
  Adventure Time, Soulm8te, and one live YouTube result. Confirm sustained
  playback, D-pad Start behavior, no popup or external window, and acceptable
  remote navigation. Provider availability, DNS, and YouTube anti-bot checks
  can still change upstream.

## v0.4.103 playback and recommendation hardening checkpoint (2026-08-19)

- The uploaded box telemetry narrowed the movie/TV failure to provider and
  watchdog behavior rather than a catalog-wide failure. VidLink reached a
  player but was abandoned after 12 seconds of `video-pending`; VidFast
  redirected from `.pro` to `.vc`, where the box WebView reported
  `ERR_SSL_PROTOCOL_ERROR`; VidSrc then reached an ad/verification gate. The
  same VidFast route was present in both the TMDb and VidSrc provider lists.
- VidFast is no longer an automatic movie, TV, or anime source on the box. The
  remaining sources stay short and fail closed when a provider shows a gate or
  cannot load. The legacy VidFast WebView compatibility code remains only for
  already-saved/legacy routes and is not selected by the current source lists.
- A real player that has not exposed a frame is no longer immediately treated
  as dead. WebPlayer keeps the route alive, exposes a focused `Start playback`
  action from D-pad Up, and still offers Reconnect/Prev/Next/Back. A playback
  error now consumes the provider's native fallback chain before opening an
  embed or page route.
- YouTube now tries bounded native Piped streams first, then NewPipe extraction,
  then the existing embed/page fallback. Adaptive video and audio are paired,
  the quality cap is honored, and AVC is preferred for TV compatibility. Public
  Piped instances remain volatile; a failed instance is not treated as proof
  that YouTube itself is unavailable.
- YouTube recommendations now use recent watches, saved searches, and watched
  title signals, filter obvious low-quality/noise results, label channels, and
  provide refresh plus per-tab cache invalidation. Opening a result records the
  watch signal before playback, so the row can adapt on the next load.
- Local verification passed `:app:assembleDebug`, `:app:assembleRelease`,
  `:app:lintDebug`, `:app:testDebugUnitTest` (no unit-test sources), and
  `git diff --check`. The API-30 TV emulator installed and launched the debug
  build, and a real YouTube video rendered after Piped instances failed and
  the NewPipe AVC fallback was selected. This does not replace the physical
  VSeeBox gate.
- Release: v0.4.103 / versionCode 117 was published by GitHub Actions run
  `32327225017`. The non-draft, non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.103`; its
  `dt-streamz.apk` asset is 13,081,796 bytes with hosted SHA-256
  `72DDAFC441C20A86229A86F4F5354A0E1C6549BC3BB4A419CDC857A8CFC1D274`.
  The hosted APK reports package `com.dt.streamz`, version `0.4.103`,
  versionCode `117`, and the expected
  `CN=DT Streamz, O=Personal, L=Local, C=US` signing certificate. The local
  release hash was different because CI packaging is not byte-for-byte
  deterministic; package/version/signing identity matched.
- Diggy-owned next test: install v0.4.103 on the physical VSeeBox and test one
  movie, one TV episode, and one YouTube video. Confirm sustained playback,
  D-pad focus on `Start playback`, no popup/external window, and acceptable
  remote navigation. Provider availability and YouTube anti-bot behavior can
  still change upstream.

## v0.4.102 VidNest / episode-continuity release checkpoint (2026-08-17)

- Root cause confirmed from the live provider surface: `vidnest.fun/anime/...`
  normally returns an HTTP 200 page shell, but its client-side server lookups
  can independently return MegaPlay HTTP 404 or another mirror failure. When
  all of VidNest's internal attempts are exhausted, the page displays a 404
  error even though the outer page itself was reachable. This is not evidence
  that every mirror in the app is permanently dead.
- WebPlayer now recognizes VidNest's visible client-side error state, retries
  that exact route twice with a bounded cache-busting key, handles a real
  main-frame HTTP error, and avoids marking the entire VidNest host dead for a
  route-specific 404/timeout. A genuine transport failure still uses the
  existing dead-host and mirror-walk safeguards.
- Native MegaPlay handoff now retains the original source list. If MegaPlay
  fails and VidNest also exhausts its mirrors, the error path can still open
  the English-Dub server picker instead of leaving only Retry.
- Continue Watching details now keeps an unfinished zero-position episode
  visible as `Play Ep N`; this is the expected state after a provider fails
  before the first frame. The existing `Next Ep N` action returns alongside
  it, and the in-player Prev/Next bar remains available from D-pad Up.
- Local verification passed `:app:assembleDebug`, `:app:assembleRelease`,
  `:app:lintDebug`, and `:app:testDebugUnitTest` (no unit-test sources). The
  API-30 TV emulator accepted the debug APK install and brought
  `com.dt.streamz.debug/com.dt.streamz.MainActivity` to the foreground.
- Release contents: v0.4.102 / versionCode 116 was committed as `9fadb6b`,
  tagged, and published by GitHub Actions run `32108771526`. The non-draft,
  non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.102`; its
  `dt-streamz.apk` asset is 13,065,412 bytes and the updater URL returned HTTP
  200 with `application/vnd.android.package-archive`.
- The hosted APK reports package `com.dt.streamz`, version `0.4.102`,
  versionCode `116`, and the expected `CN=DT Streamz, O=Personal, L=Local,
  C=US` signing certificate. The physical VSeeBox remains the gate for actual
  VidNest retry, English audio, remote focus, and long-session buffering.

## Audio-language repair checkpoint (2026-08-03)

- AniList anime now exposes `English Dub` and `Original Japanese Audio + Subtitles` as explicit choices. The picker always presents English Dub first, including when opened from the in-player audio switch.
- The old global `audio_pref` shortcut was removed from routing so a previous Sub selection cannot hide the English-Dub option on Naruto Shippuden or another anime.
- Local verification passed before this release bump: debug and release APK assembly, `lintDebug`, `git diff --check`, and `testDebugUnitTest` (the project currently has no unit-test sources). This release is 0.4.65 / versionCode 79.
- v0.4.65 is now published as the non-draft `dt-streamz.apk` GitHub release asset. The repository moved to `MaxxTopia/dt-streamz`; the old `dtman-gif/dt-streamz` updater API redirects to the same v0.4.65 release.
- A live read-only check confirmed the VidNest Naruto Shippuden routes for AniList 1735 episode 1 return HTTP 200, and both current provider endpoints return encrypted source payloads for `dub` and `sub`. This is provider-route evidence, not physical-box playback proof.
- Diggy-owned verification remains: install the rebuilt APK on the VSeeBox, open Naruto Shippuden, select `English Dub`, confirm English voices and duration, press the in-player audio switch, and confirm no popup or external window appears. Titles without an upstream English dub must remain honestly unavailable rather than being labeled dubbed.

## Section and playback audit checkpoint (2026-08-03)

- Search and scroll no longer activate a tab from incidental focus. Tabs require an explicit OK/Enter or pointer activation, and search grids keep their focus geometry inside the content area.
- Movies, TV, and Anime search now apply both the catalog kind and a non-YouTube provider guard. Each section's For You row applies the same section-aware filter, while YouTube remains in its dedicated tab.
- The search editor replaces the previous query on the first new input after reopening, so changing sections does not silently concatenate stale text.
- The WebView accepts the current VidFast domain migration, detects known ad or verification gates, blocks the failed mirror, and continues through the ordered fallback list. Failure overlays are opaque so an ad page cannot remain visible behind an error message.
- Emulator evidence covered Movies `venom` search and scroll, Anime `naruto` search, TV `office` search, global Search scroll, section For You rows, and Naruto Shippuden's English-Dub-first picker. Venom playback reached the VidFast player after VidLink was blank and displayed a real movie frame; no popup or ad page was visible in the successful path.
- The reviewed tree passed debug and release assembly, `lintDebug`, `testDebugUnitTest` (the project currently has no unit-test sources), and `git diff --check`.
- Remaining boundary: the physical VSeeBox remote, DNS, audio output, subtitles, long-session buffering, and every upstream mirror still require a human box smoke test. No live release was pushed from this audit pass.

## Cross-surface playback audit checkpoint (2026-08-03)

- The reviewed debug APK was installed on the API-30 `Television_1080p`
  emulator after the full debug/release assembly, lint, and unit-test gate.
- A fresh search for Naruto Shippuden opened the details view, then the audio
  picker. `English Dub` was the first visible choice and the route was
  `https://vidnest.fun/anime/1735/1/dub`; the original-audio/subtitle route was
  also present.
- The embedded VidNest player reported a 23:34 duration. After pressing Play,
  the emulator UI reported 25 seconds of elapsed playback after the startup
  wait. No ad/verification page, popup, second window, fatal exception, or app
  ANR marker appeared in the smoke run.
- The physical VSeeBox remains the release boundary for remote focus, actual
  English audio output, DNS, long-session buffering, and non-emulator display
  performance. The app's existing hardware-accelerated WebView, late playback
  acceptance, host-blocker passthrough, and reconnect control remain in place;
  no speculative renderer change was made without physical-box evidence.

## Episode-title propagation checkpoint (2026-08-03)

- AniList streaming episode names are now combined with a TVMaze fallback for
  anime and series. Missing upstream names remain honest as `Episode N` rather
  than blocking the details screen.
- The title is carried through the episode list/grid, audio picker, player
  overlay, Continue Watching, and Library labels. Saved watch entries preserve
  the title while remaining compatible with older entries.
- The rebuilt debug APK was installed on the API-30 TV emulator. Solo Leveling
  showed `Episode 1 · I'm Used to It` and additional real episode names; the
  audio picker listed `English Dub` first and the player overlay retained the
  full show and episode title. The VidNest player reached 7 seconds of a
  23:40 stream with controls visible.
- The physical box remains the release boundary for remote focus, actual audio
  output, DNS, and long-session buffering. No live APK publication was made
  from this local verification pass.

## v0.4.66 live release checkpoint (2026-08-03)

- The reviewed episode-title and playback-flow changes are committed as
  `36b13ea`, pushed to `main`, and tagged `v0.4.66`.
- The local release gate passed debug and release assembly, `lintDebug`,
  `testDebugUnitTest`, and `git diff --cached --check`. The only build warning
  remains the existing deprecated WebView `databaseEnabled` API.
- GitHub Actions run `30861217260` completed successfully in 4m34s. The
  non-draft, non-prerelease release contains the signed `dt-streamz.apk` asset:
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.66`.
- The APK is version `0.4.66` / versionCode `80`. The physical VSeeBox was not
  directly ADB-connected during publication, so its updater or manual update
  check remains the final device-side step. A previously installed debug
  package may appear separately because the release package uses the non-debug
  application ID.

## Top-tab focus indicator checkpoint (2026-08-03)

- The top tab strip now keeps content selection separate from remote focus.
  Left/Right moves the focus highlight and the white pill follows the focused
  tab; the section changes only after OK/Enter or pointer activation.
- The custom indicator preserves the full tab-row geometry, including the
  far-right Settings tab, and clears stale focus when the remote returns to
  content. This avoids the old invisible-focus state without restoring the
  accidental tab switches caused by scrolling.
- API-30 `Television_1080p` emulator verification covered Home -> tab focus,
  focus on Anime while Movies content remained active, OK selection into Movies,
  and traversal through Settings. The release gate is pending for v0.4.67.

## v0.4.67 live release checkpoint (2026-08-04)

- The tab-focus repair is committed as `494b299`, pushed to `main`, and tagged
  `v0.4.67`.
- The release gate passed debug and release assembly, `lintDebug`,
  `testDebugUnitTest`, and `git diff --check`. The existing deprecated WebView
  `databaseEnabled` warning remains the only build warning.
- GitHub Actions run `30880406830` completed successfully in 4m38s. The
  non-draft, non-prerelease release contains `dt-streamz.apk` and its download
  URL returned HTTP 200:
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.67`.
- The APK is version `0.4.67` / versionCode `81`. The physical VSeeBox was not
  directly ADB-connected, so it must complete its normal updater or manual
  install step before the fix is physically installed on that device.

## v0.4.68 playback-label and buffering release (2026-08-04)

- Playback keeps the show and episode title for routing, watch history, and
  episode navigation, but no longer renders that label over the native player
  or the embedded WebView player. Common embed-host `You're Watching / title`
  headers are also hidden after late provider re-renders using sparse delayed
  checks; the repair is bounded so it does not continuously scan the player
  during playback.
- Native VOD playback now keeps a 30-second minimum / 180-second maximum
  cushion and waits up to 8 seconds after a rebuffer before resuming. Segment
  connections remain alive for short Wi-Fi dips with 15-second connect and
  30-second read timeouts. Live playback keeps its separate low-latency buffer.
- Local verification passed debug and release assembly, `lintDebug`,
  `testDebugUnitTest` (no unit-test sources), and `git diff --check`. The API-30
  TV emulator showed a real VidFast player frame with the provider title absent
  from the rendered screen and accessibility tree; the physical box and a
  long continuous playback soak remain the release boundary.
- The change is committed as `c91c1a3`, pushed to `main`, and published as
  `v0.4.68`. GitHub Actions run `30888511978` succeeded. The signed
  `dt-streamz.apk` asset is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.68`, returned HTTP
  200, and has SHA-256
  `f90b3ad3ba964fe56b03682d81d38217030155fd89be973a3824012a5085b683`.
- The default native YouTube choice remains `Smooth (<=720p, recommended)`;
  it is a box-safe cap, not universal adaptive bitrate. Movie/anime embeds
  choose quality upstream, so sustained throughput and low packet loss are
  still required. If the physical box continues to buffer, test `Settings ->
  Video quality -> Data saver`, then compare 5 GHz or Ethernet against the
  current Wi-Fi path and record the exact title/server.

## Continue Watching identity incident and fail-closed checkpoint (2026-08-08)

- Incident: after an app restart, `VidSrcProvider` no longer had the in-memory
  search result for a persisted Continue Watching entry. Its old fallback
  treated an unknown title as a movie. Rick and Morty's canonical IMDb id
  `tt2861424` resolves to TMDb TV id `60625`, but the stale path constructed
  `/movie/60625`. A live VidLink check showed that route was a different
  adult-marked record, while `/tv/60625/1/1` was the Rick and Morty route.
  This was a provider identity/type collision, not content belonging to the
  selected Rick and Morty episode.
- Fix: the provider now re-derives the media type from the canonical IMDb to
  TMDb lookup on cold start, rejects cached-vs-canonical type mismatches,
  rejects TMDb records marked adult, and refuses to build any URL when the
  type cannot be verified. TV and movie paths are constructed only from the
  verified type.
- Fix: Continue Watching now re-hydrates and verifies provider id, title id,
  saved kind, and the exact canonical episode id before resolving streams.
  Invalid or stale entries are refused/removed; an empty or failed source
  resolution never opens the player.
- Fix: WebView playback keeps the unsafe-content boundary active for the
  entire session. Known explicit hosts/paths are blocked even when ordinary
  ad blocking is disabled, unsafe/adult page markers are checked before a
  mirror is accepted, and the former blanket late-playback blocker bypass was
  removed. A bad mirror is stopped and the next mirror is tried, or playback
  fails closed.
- Verification: `:app:assembleDebug`, `:app:assembleRelease`, `:app:lintDebug`,
  and `:app:testDebugUnitTest` passed on 2026-08-08. Direct checks confirmed
  the canonical TV route and reproduced the wrong movie route's adult marker.
  The physical VSeeBox has not yet been updated or tested; that device-side
  install and a real Continue Watching cold-resume are still the final field
  gate.

### Risk register

| Failure mode | Detection | Mitigation / plan B | Residual boundary |
|---|---|---|---|
| Persisted entry loses provider type after restart | Canonical lookup disagrees or returns no type | Refuse URL construction; require reopening from Search | A provider outage may make a valid title temporarily unresumable |
| Provider returns the wrong catalog type for a numeric id | Cached kind differs from canonical TMDb kind | Reject the entry and do not route to WebView | Depends on canonical metadata being available and correct |
| Mirror returns explicit or unrelated HTML with HTTP 200 | Adult marker/unsafe marker in page metadata or known unsafe request host/path | Stop mirror, mark it failed, walk to the next verified source, or show a blocked error | A novel unsafe payload that contains none of the detectable signals cannot be proven safe by a third-party WebView |
| Late ad or redirect request appears after playback begins | Unsafe host/path interception or top-level cross-domain redirect | Block the request; normal ad blocker remains active; no popup window | Third-party embed behavior can change upstream |

Locked decision: an unverified or mismatched provider identity fails closed. The
app must never guess `Movie` for a persisted title merely because that is the
easiest fallback. An absolute guarantee against every future third-party embed
failure would require removing third-party embeds or adding server-side media
fingerprinting; this release closes the reproduced identity collision and the
known unsafe-content paths without claiming that uncontrolled upstream HTML is
infallible.

## v0.4.92 fail-closed release checkpoint (2026-08-08)

- Release contents: the provider identity guard, strict Continue Watching
  validation, always-on unsafe WebView boundary, and the adult-marked TMDb
  rejection shipped as commit `eb13af1` / tag `v0.4.92`. No unrelated telemetry
  worker or untracked workspace files were included.
- Local gate: debug and release APK assembly, `lintDebug`,
  `testDebugUnitTest`, and `git diff --cached --check` passed. The local
  release metadata is version `0.4.92` / versionCode `106`; the only compiler
  warning is the existing deprecated WebView `databaseEnabled` API.
- Hosted gate: GitHub Actions run `31286780014` completed successfully. The
  non-draft, non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.92` and the
  `dt-streamz.apk` asset returned HTTP 200 at
  `https://github.com/MaxxTopia/dt-streamz/releases/download/v0.4.92/dt-streamz.apk`.
- Device boundary: the physical VSeeBox has not been updated or tested from
  this session. Diggy's final field check is to install v0.4.92, cold-launch
  the app, select the existing Rick and Morty Continue Watching card, verify
  the exact saved episode opens, and confirm that a provider failure now shows
  a blocked/unavailable message instead of opening an unrelated player.
- Next best move: after that test, record the exact device result, provider
  mirror, and whether playback reached the selected episode. If a mirror is
  still wrong, keep the entry blocked and capture the WebView log rather than
  weakening the identity guard.

## Finished movie Continue Watching checkpoint (2026-08-08)

- Issue: movie entries stayed visible after the saved position reached the
  existing 20-second end guard. `isFinished()` was only consulted when the
  user pressed Resume; it did not remove or hide the completed movie from the
  persisted Continue Watching flow.
- Fix: `ContinueWatchingStore.entries` now filters effectively finished movie
  entries for every surface that consumes the store, including Home, Library,
  Genres, and Settings. `updatePosition` removes them from persisted history,
  and `record` cleans up older completed entries when new history is written.
  Legacy entries without `kind` are recognized by the movie episode sentinel.
- Scope boundary: finished series/anime episodes remain available so the
  existing Up Next behavior can resolve the following episode. Only movies
  leave the row automatically.
- Verification: the full debug/release assembly, `lintDebug`,
  `testDebugUnitTest`, and `git diff --check` passed after the change. Release
  publication is the remaining step for this checkpoint.

## v0.4.93 finished-movie release checkpoint (2026-08-08)

- Release contents: the completed-movie filtering/removal fix shipped as
  commit `6a3db9d` / tag `v0.4.93`. The version is `0.4.93` / versionCode
  `107`; unrelated telemetry and untracked workspace files were preserved.
- Hosted gate: GitHub Actions run `31291838465` completed successfully. The
  non-draft, non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.93` and its
  `dt-streamz.apk` asset returned HTTP 200 at
  `https://github.com/MaxxTopia/dt-streamz/releases/download/v0.4.93/dt-streamz.apk`.
- Device boundary: install v0.4.93 on the physical VSeeBox, finish or seek a
  movie to within roughly 20 seconds of its duration, exit playback, and
  confirm it disappears from Continue Watching on Home and Library. A normal
  unfinished movie and a finished TV episode should remain available for
  their respective resume/Up Next behavior.

## v0.4.94 English Dub caption-default release checkpoint (2026-08-09)

- Scope: English Dub anime sources now carry an explicit captions-off default
  through the route and mirror fallback metadata. Original Japanese Audio +
  Subtitles remains captions-on by default. The provider's own caption button
  can still re-enable subtitles during playback.
- Implementation: AniList/VidNest, Anikai, and GogoAnimeBy source builders set
  the per-source default. The WebView applies a bounded initial caption-off
  repair because VidNest currently marks an English text track DEFAULT even on
  its `/dub` route; the repair stops after the initial load window so a manual
  caption choice is respected.
- Verification: debug/release assembly, `lintDebug`, `testDebugUnitTest`, and
  `git diff --check` passed. The debug APK was installed on the `Television_1080p`
  emulator, Naruto: Shippuden Episode 1 English Dub loaded from the real
  VidNest URL, and WebView inspection confirmed the caption-off flag and all
  text tracks in `disabled` mode.
- Release contents: v0.4.94 / versionCode 108 is committed as `839024a`,
  tagged `v0.4.94`, and published from the signed release workflow. The
  release is non-draft/non-prerelease at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.94`.
- Hosted gate: GitHub Actions run `31329716510` completed successfully. The
  `dt-streamz.apk` asset is live and returned HTTP 200 at
  `https://github.com/MaxxTopia/dt-streamz/releases/download/v0.4.94/dt-streamz.apk`.
- Release/device boundary: the physical VSeeBox has not yet been updated or
  tested. It still needs the final English Dub subtitle check and a short
  playback/buffering check.
- Next best move: install v0.4.94 on the VSeeBox and test English Dub with
  captions off, manually turn captions on, and exercise the provider's player
  controls during a short buffer stall.

## English Dub physical follow-up (2026-08-10, unreleased)

- Field result: after installing v0.4.94 on the physical box, Naruto:
  Shippuden English Dub still started with subtitles visible. v0.4.94's
  one-shot track repair was therefore not sufficient on the real box.
- Diagnosis: the current VidNest player adds caption tracks asynchronously and
  its player bundle can restore a caption preference during startup. The
  emulator reproduced the provider route and confirmed the previous repair
  could leave a later-added track outside its timer window.
- Local follow-up: the English Dub WebView now resets only VidNest's caption
  preference to off, watches the bounded startup window for late-added tracks,
  and stops that watcher when the user interacts with the caption control.
  This preserves manual re-enabling instead of continuously forcing captions
  off.
- Verification: debug/release assembly, `lintDebug`, `testDebugUnitTest`, and
  `git diff --check` passed. The emulator loaded the real Naruto English-Dub
  VidNest route; the provider preference was `false`, a synthetic late track
  was disabled, and a track added after the simulated caption-control
  interaction remained untouched.
- Release transition: this follow-up was included in the combined v0.4.95
  release below. The physical VSeeBox still needs the final field check.

## v0.4.95 Continue Watching WebView resume release checkpoint (2026-08-10)

- Issue: native playback already carried saved positions, but DirectEmbed
  anime/movie routes did not report the WebView HTML5 video's `currentTime`.
  Continue Watching therefore stayed at its initial position and reopened
  those episodes from the beginning.
- Fix: the WebPlayer now receives the route's saved position, seeks the
  provider video after metadata is available, saves position/duration every
  two seconds, and captures a final position when the route is left. The
  existing source picker continues to carry the same resume position into the
  selected Sub/Dub player.
- Verification: debug assembly, `lintDebug`, `testDebugUnitTest`, and
  `git diff --check` passed. On the API-30 TV emulator, Naruto: Shippuden
  Episode 1 played to about 84.9 seconds, was exited, reopened from Continue
  Watching, and the real VidNest WebView reported `targetMs=84853` with the
  HTML5 video resumed from that saved point.
- Release contents: the WebView resume fix, English Dub caption follow-up,
  and version bump shipped as commit `1194195` / tag `v0.4.95`. The release is
  version `0.4.95` / versionCode `109`.
- Hosted gate: GitHub Actions run `31344741457` completed successfully. The
  non-draft, non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.95`; its
  `dt-streamz.apk` asset returned HTTP 200 at
  `https://github.com/MaxxTopia/dt-streamz/releases/download/v0.4.95/dt-streamz.apk`.
- Device boundary: the signed v0.4.95 APK was installed on the API-30
  `Television_1080p` emulator and the app opened at versionCode 109. The
  physical VSeeBox has not yet been updated or tested. Diggy's next check is
  to install v0.4.95, resume Naruto: Shippuden after a short watch, confirm
  the saved position, and verify English Dub captions start off while manual
  captions can still be enabled.

## Playback smoothness, Adventure Time, captions, and debug-upload follow-up (2026-08-12, v0.4.96)

- Buffering diagnosis: auto telemetry was already fire-and-forget on
  `Dispatchers.IO`, so it was not on the WebView playback hot path. The
  VidFast provider was instead choosing its highest rendition when its
  `level` preference was missing/Auto. Fresh or Auto VidFast sessions now
  start at 720p, preserve an explicit user/provider choice, set media
  `preload=auto` during the short startup window, and deduplicate repeated
  blocked-host diagnostics so ad-heavy mirrors do not churn the log ring.
- Fallback diagnosis: a dead mirror could expose a `<video>` element before
  its media had loaded and be accepted as playable. The WebView probe now
  distinguishes ready, pending, and cross-origin wrapper signals; pending
  real players receive the normal startup window, while an element that
  never becomes ready can advance to the next mirror.
- Caption follow-up: the English-Dub bootstrap now walks same-origin provider
  frames, normalizes event callbacks to the document before querying tracks,
  sweeps every 750 ms for up to 120 seconds, and still stops when the user
  interacts with the caption control. This is bounded to avoid decoder/UI
  contention and preserves manual caption re-enabling.
- Debug upload diagnosis: the telemetry worker's conservative request ceiling
  rejected large full-ring snapshots. The app now sends the newest diagnostic
  lines, trims long entries, and keeps the JSON body under 3 KB while
  reporting the original `count` and sent-line count. The live endpoint
  accepted a real emulator upload from v0.4.95-debug with `count: 43` and
  `sent: 36`.
- Verification: debug/release assembly, `lintDebug` (0 errors, existing
  warnings only), `testDebugUnitTest` (no test sources), and `git diff --check`
  passed. The rebuilt release APK installed on `Television_1080p` as
  versionCode 110. Adventure Time resolved to TMDb TV id `15260`, Episode 1
  reached a ready VidFast stream with 720p segments and a healthy buffer.
  Naruto: Shippuden Episode 1 English Dub reached VidNest with
  `vds-player.captions=false` and every inspected caption track disabled.
- Release boundary: v0.4.96 / versionCode 110 was committed as `2ccacb4`,
  pushed to `main` and tag `v0.4.96`, and published by the signed GitHub
  release workflow. The public APK returned HTTP 200 at
  `https://github.com/MaxxTopia/dt-streamz/releases/download/v0.4.96/dt-streamz.apk`.
  The physical VSeeBox still needs a real-device check for buffering over the
  user's network, Adventure Time playback, English-Dub caption default, and
  the report button. Preserve the unrelated dirty `telemetry-worker` WIP and
  untracked workspace captures.

## Playback resilience audit (2026-08-12)

| Failure | Blast radius | Detection signal | Fix class | Current plan B |
|---|---|---|---|---|
| VidFast or its CDN changes/fails | SOME users to EVERYONE using that mirror | `playback_failed`, exhausted mirror logs, no ready media | REBUILD | Start at 720p, fail through the configured fallback mirrors, and expose Choose server; do not claim provider uptime. |
| Box DNS, ISP filtering, or adblock blocks the media path | SOME users, potentially every title on one box/network | blocked-host ring entries plus `video-pending`/no media | RESTART/config | Preserve the media allowlist, keep the main frame alive, and show the existing DNS/adblock guidance after all mirrors fail. |
| Provider silently raises default bitrate | EVERYONE on fresh/Auto VidFast sessions | buffering reports with a ready player but low throughput | REBUILD | Default fresh/Auto sessions to 720p while preserving explicit provider choices; the physical box test remains required. |
| VidNest changes its subtitle bootstrap | SOME anime users | caption-default complaint or provider track mode not `disabled` | REBUILD | Keep the bounded preference reset, same-origin-frame scan, and manual-control escape; ship a targeted patch if the provider contract changes. |
| Telemetry endpoint rejects or cannot receive a report | EVERYONE needing remote diagnosis, not playback itself | upload HTTP/error log and failure toast | HOT-ish client path | Compact to under 3 KB, retain the local debug viewer, and make report failure non-blocking to playback. |
| A bad release regresses all four paths | EVERYONE who installs it | assembly/lint/emulator gates plus live failure spike | REBUILD | Keep v0.4.95 as the public rollback point until the physical-box gate passes; publish only with explicit release authorization. |

### Prioritized safeguard backlog

1. Add a small versioned remote-config channel with cached last-known-good
   behavior. The first safe switches should be `vidfast_start_level`, mirror
   ordering, and a provider disable flag. This is not built in this follow-up;
   until then, provider-wide changes require a rebuild and release.
2. Add anonymous aggregate counters for `playback_failed`, ready-player
   buffer stalls, and report-upload failures, then route only thresholded
   incidents through the existing telemetry/Discord alert path. Do not upload
   viewing history or raw URLs as a detector.
3. After the physical VSeeBox check, decide whether a separate low-bandwidth
   preference is needed. Do not raise the default above 720p based only on the
   emulator's faster network.

## Naruto catalog identity, server fallback, and YouTube live DVR (2026-08-15, v0.4.97)

- Naruto regression boundary: the search path allowed AniList, Anicrush, and
  TV-shaped VidSrc results to compete for the same title. Continue Watching
  persisted the winning provider/title key, so an older or removed key could
  open a different episode list before failing. The corrected catalog now
  treats AniList id `1735` as the canonical Naruto: Shippuden identity,
  migrates known saved aliases while preserving episode/resume state, compares
  saved and resolved titles before playback, and removes unverifiable stale
  entries instead of routing them to a guessed source.
- Source boundary: the canonical result resolves the existing VidNest routes
  with an explicit English Dub and Original Japanese Audio + Subtitles picker.
  The live VidNest player currently exposes Aniwave, Megaplay, and Anitaku
  server paths with automatic fallback. The old AnimeKai/Aniwatch-family
  scraper remains inactive because its resolver is Cloudflare/DNS dependent;
  it is not allowed to compete with the canonical AniList identity. No mirror
  URL is invented when AniList is unavailable; the known Naruto title is
  omitted rather than replaced by a seasonal/no-picker result.
- YouTube live boundary: a live HLS timeline is checked after playlist refresh
  for a seekable DVR window. When available, the TV player exposes DVR start,
  30-minute rewind/forward, and Go live controls in the remote options panel;
  the native Media3 time bar remains available when the box exposes it.
- Verification: the debug APK compiled and installed on the API-30 TV
  emulator. A real AniList search produced one canonical Naruto series result;
  details showed 500 flat episodes, Episode 320 was directly visible, the
  source picker showed English Dub plus Original Japanese Audio + Subtitles,
  and the real VidNest Episode 320 Dub route reached playback. A current
  YouTube live HLS result played natively, reported a seekable DVR window, and
  displayed all four DVR controls; tapping DVR start did not crash playback.
- Release boundary: v0.4.97 / versionCode 111 was committed as `fb4014c`,
  pushed to `main` and tag `v0.4.97`, and published by GitHub Actions run
  `31914896564`. The non-draft, non-prerelease release asset returned HTTP 200
  at `https://github.com/MaxxTopia/dt-streamz/releases/download/v0.4.97/dt-streamz.apk`.
  The hosted APK is versionCode 111 / versionName 0.4.97 and carries the same
  release signing certificate as the local build.
- Device boundary: the physical VSeeBox remains the human gate for Continue
  Watching migration, Naruto Episode 320 Dub/captions, server fallback, and a
  current YouTube live DVR.

### Added risk register entries

| Failure | Blast radius | Detection signal | Fix class | Current plan B |
|---|---|---|---|---|
| Anime providers return the same title with different episode identities | SOME anime users; Naruto was directly affected | duplicate normalized title, title/episode identity mismatch on resume | REBUILD | Canonical AniList catalog, known-entry migration, fail-closed stale-entry removal, explicit Dub/Sub picker |
| YouTube live HLS has a finite or missing DVR window | SOME live broadcasts | live source but `isCurrentMediaItemSeekable` false or duration unavailable | RESTART/provider boundary | Keep native live playback, show DVR controls only for a verified window, and retain Go live; a provider that publishes no DVR cannot be made rewindable by the client |

## Episode grid, watch history, and skip controls (2026-08-15, v0.4.98 pending)

- Episode surface: the canonical Naruto: Shippuden details page keeps its
  dense square grid for the 500-episode catalog. Cards now use green for
  completed episodes, yellow for strict filler, and muted red for unwatched
  episodes, with a visible legend and filler label for remote/accessibility
  clarity. Short catalogs use the same status colors in their episode rows.
- Watch state: the single Continue Watching row now carries a bounded list of
  completed episode ids. Position updates mark an episode complete near its
  end, clean native/embed end events mark it explicitly, and selecting a new
  episode carries the prior history forward. This avoids confusing the latest
  resume row with the entire watched history.
- Navigation: when a resume point exists, `Next Ep N` sits beside Resume on the
  details page. The in-player D-pad control is also labeled `Next Episode` for
  native and WebView playback.
- Skip behavior: VidNest's documented/provider preference is set to skip intro
  during startup. A bounded WebView watcher clicks only a visible lower-player
  Skip Intro/Outro/Opening/Ending control when the provider exposes one; it
  never seeks to guessed timestamps. If no outro marker is supplied by the
  provider, the app leaves that segment untouched.
- Verification: release/debug assembly, `lintDebug`, `testDebugUnitTest`, and
  `git diff --check` passed. The API-30 `Television_1080p` emulator opened the
  debug build, showed 500 flat episodes, Resume Ep 320 plus Next Ep 321, the
  three-color legend, and filler labels in the rendered grid. No crash was
  observed in the app launch, Anime tab, or Naruto details path.
- Release boundary: v0.4.98 / versionCode 112 was committed as `2027dff`,
  pushed to `main` and tag `v0.4.98`, and published by GitHub Actions run
  `31915749977`. The non-draft, non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.98`; its APK
  returned HTTP 200 at
  `https://github.com/MaxxTopia/dt-streamz/releases/download/v0.4.98/dt-streamz.apk`.
  Hosted metadata is `com.dt.streamz` / versionCode 112 / versionName 0.4.98
  and the release signing certificate is `CN=DT Streamz, O=Personal, L=Local, C=US`.
- Device boundary: the physical VSeeBox still needs the human check for card
  colors, completed-history persistence after watching several episodes,
  Next Episode behavior, English Dub captions, and provider skip controls.

### Added risk register entries

| Failure | Blast radius | Detection signal | Fix class | Current plan B |
|---|---|---|---|---|
| Provider changes or omits intro/outro markers | SOME anime users | no visible skip control or provider preference ignored | REBUILD/provider boundary | Never guess seek times; retain the manual player controls and Next Episode button |
| Watch history is lost or grows without bound | ONE title / local device | episode colors disappear or serialized entry grows unexpectedly | REBUILD | Keep one Continue Watching row, deduplicate ids, and treat missing history as unwatched rather than guessing |

## Audio-scoped anime fallback checkpoint (v0.4.99)

- Reproduced failure: VidNest's canonical Naruto Shippuden Episode 323 Dub
  route is `https://vidnest.fun/anime/1735/323/dub`. The live provider shell
  starts on Aniwave and keeps the `dub` mode when it internally tries another
  server. The app's `WebPlayer` was instead treating the sibling Original
  Japanese/Subtitles source as a generic mirror, so a failed Dub page could
  silently become Japanese audio with captions.
- Repair: automatic DirectEmbed fallbacks and the exhausted-mirror picker now
  require the same audio variant as the selected source. The intentional
  in-player Sub<->Dub picker still receives both variants, so this is not a
  removal of the user's manual language choice.
- Live endpoint evidence for AniList 1735 / episode 323: the VidNest Aniwave
  Dub endpoint returned HTTP 200, the Megaplay Dub endpoint returned HTTP 404,
  and the Anitaku endpoint returned HTTP 502. This confirms that server
  failure is real, but does not justify crossing from Dub to Sub.
- Verification: debug/release assembly, `lintDebug`, `testDebugUnitTest`,
  `git diff --check`, and the shipped-script ASCII check passed. The API-30
  TV emulator opened Episode 323 through the exact `/dub` route, reached a
  23:35 VidNest player, kept captions off, and exposed the Aniwave/Megaplay/
  Anitaku server menu. Selecting Aniwave kept playback running.
- Release: v0.4.99 / versionCode 113 was committed as `aec4475`, pushed to
  `main`, tagged `v0.4.99`, and published by GitHub Actions run
  `31930745916`. The non-draft, non-prerelease release is live at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.99`; its
  `dt-streamz.apk` asset returned HTTP 200 and has SHA-256
  `3CCE9A037A8A99E753BF25E19E34A68EF229FC9A0CEFC15711AE9C080EDBA5B7`.
  Hosted metadata is `com.dt.streamz` / versionCode 113 / versionName 0.4.99,
  signed with `CN=DT Streamz, O=Personal, L=Local, C=US`.
- Device boundary: the physical VSeeBox still owns the final check for
  Episode 323 English voices, captions-off startup, and provider-side Aniwave
  fallback behavior.

### Added risk register entry

| Failure | Blast radius | Detection signal | Fix class | Current plan B |
|---|---|---|---|---|
| A failed anime Dub mirror falls through to the sibling Sub source | SOME anime users; language is wrong while playback appears healthy | selected `/dub` route followed by a `/sub` sibling load or captions becoming enabled | REBUILD | Keep fallback and manual-server candidates in the selected audio variant; let VidNest's own Aniwave/Megaplay/Anitaku fallback preserve `/dub` |

## Native MegaPlay Dub recovery checkpoint (v0.4.100)

- Root cause: VidNest's MegaPlay adapter calls
  `https://animex.animanga.fun/anime/1735/323/dub`, which currently returns
  HTTP 404. The public MegaPlay embed shell for the mapped Anikoto id is also
  stale, but MegaPlay's AJAX source endpoint still accepts the live Anikoto
  episode embed id (`8204`) when called as an XMLHttpRequest and returns an
  HLS manifest. An app-shaped request returned HTTP 200 for both the source
  JSON and the HLS master playlist.
- Repair: `MegaPlayResolver` resolves the canonical Naruto Shippuden
  AniList id (`1735`) through the current Anikoto episode catalog (`1498`),
  asks MegaPlay for the Dub HLS source, and exposes it as a native Media3
  source. The existing VidNest Dub and Sub sources remain available as
  fallbacks/manual choices. Native playback now carries provider referer and
  origin headers through `Route.Player` so CDN manifests and segments receive
  the same request context as the embed. Media3 also rewrites the current
  MegaPlay `*.sugevideo.xyz/anime/...` segment host to the equivalent
  `cdn.watching.onl/anime/...` path; the CDN-hosted segments returned HTTP 200
  and the original segment host failed DNS on the API-30 TV emulator.
- Verification: `:app:assembleDebug`, `:app:assembleRelease`, and
  `:app:lintDebug`, and `:app:testDebugUnitTest` passed. Live read-only checks
  confirmed the current Anikoto mapping, MegaPlay source response, HLS master
  response, and CDN-hosted media segments. After installing the debug APK on
  the API-30 TV emulator, Episode 323 resolved to the native MegaPlay HLS
  source, produced H.264 decoder output without the prior segment connection
  error, and auto-advanced to Episode 324. The release artifact is version
  `0.4.100` / versionCode `114`.
- Device boundary: the physical VSeeBox still needs the human test for
  Episode 323 native MegaPlay startup, sustained playback, captions-off
  startup, resume position, and the VidNest Dub backup if the CDN is
  unreachable from that box.

### Added risk register entry

| Failure | Blast radius | Detection signal | Fix class | Current plan B |
|---|---|---|---|---|
| Anikoto/MegaPlay changes the episode catalog or CDN request contract | Naruto Dub playback | resolver log, empty HLS response, segment-host failure, or native player error | REBUILD/provider boundary | Keep the existing VidNest Dub route and manual server menu; never fall through to Sub automatically |

## Server-picker and same-language fallback follow-up (v0.4.101)

- Live checks for Naruto Shippuden Episodes 318-326 returned HTTP 200 for the
  current Anikoto episode mapping, MegaPlay source JSON, and HLS master. The
  provider is currently healthy in that range; the remaining user-facing issue
  was navigation and failure handling, not a missing source ID.
- Repair: the source picker now separates `English Dub` from `Japanese + Sub`,
  starts in the Dub group, sorts the recommended/native source first, labels
  the web player as a backup, hides noisy raw URLs, and requests focus after
  the LazyColumn row is composed. A failed native source now automatically
  advances to the next same-language candidate without ever selecting Sub.
  MegaPlay also has a 12-second native-start watchdog for boxes that stay in
  `BUFFERING` without emitting a fatal Media3 error, so the app reaches VidNest
  Dub automatically instead of leaving a permanent spinner.
- Verification: debug build, lint, and the unit-test task passed. On the API-30
  TV emulator, the picker showed `English Dub (2)`, focused MegaPlay item 1,
  moved to VidNest item 2 with D-pad Down, returned with D-pad Up, and played
  MegaPlay through H.264 decoding before auto-advancing from Episode 323 to
  Episode 324.
- Release state: included in v0.4.101 / versionCode 115 for the documented
  GitHub Actions release. The physical VSeeBox still owns the final remote
  test for native MegaPlay startup, sustained playback, captions-off startup,
  and the automatic VidNest Dub handoff when MegaPlay is unavailable.
- Live release: v0.4.101 was committed as `1583309`, tagged, and published by
  GitHub Actions run `32004910974`. The non-draft, non-prerelease release is
  live at `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.101`;
  its `dt-streamz.apk` asset is 13,065,412 bytes, and the latest-download
  updater URL returned HTTP 200 with the Android APK content type. The local
  signed artifact SHA-256 is
  `C897ABA5C5F263CD2FDC3FA7898A4FE52CC139C32921DFE06A0CA5831B5C02D9`.

## Product improvement audit (2026-10-26, advisory; no code changes)

The highest-value next action is the physical VSeeBox smoke test. The current
APK is source/build verified, but the real remote, DNS, provider reachability,
focus behavior, and sustained playback are still unverified.

### Prioritized safeguard backlog

1. **Last-known-good catalog and provider status (P1):** persist the last
   successful browse snapshot, show `Updated ...` plus a retry affordance, and
   distinguish `temporarily unavailable` from a genuinely empty catalog. The
   current `BrowseCache` is memory-only and a failed fetch becomes an empty row
   in the UI.
2. **Honest, stronger For You ranking (P1):** add local `Not interested` and
   `More like this` signals, score recency/provider health/diversity, and label
   cold-start fallback as `Popular now` until the app has real preference data.
   The current model learns from searches and watches, but has no negative
   feedback.
3. **Twitch archive depth (P1):** add `Load older`, archive search/filter, pin
   from search results, and VOD resume. The current archive intentionally
   loads only the newest twelve broadcasts.
4. **Contract tests and box smoke script (P1):** add pure tests for the
   recommender rotation, Twitch response parsing/VOD URL construction, and
   resume thresholds. Keep the API-30 emulator smoke test and the physical-box
   checklist separate; the current unit-test task has no test sources.
5. **Optional remote provider controls (P2):** if this becomes a broader
   distribution, add a versioned JSON control document on the existing Worker
   for provider disable/enable, banners, and refresh limits. Cache the last
   known-good document, fail open, and never make startup depend on it. This is
   not the first move for a personal sideloaded APK because it adds another
   critical dependency.

### Risk register

| Failure | Blast radius | Detection signal | Fix class | Plan B |
|---|---|---|---|---|
| Twitch GraphQL or playback-token contract changes | EVERYONE using Twitch | search/archive responses are empty or PAT/VOD HLS resolution fails repeatedly | REBUILD | Preserve cached channels/VOD metadata, show a clear provider error, and keep the ordinary player retry path; ship a provider adapter repair |
| TMDb or a movie provider returns empty/blocked data during refresh | EVERYONE opening Movies/TV during the incident | refresh replaces a populated row with an empty row or repeated HTTP/parse failures | REBUILD | Serve the last successful snapshot and expose provider retry/status instead of silently hiding the row |
| Five-minute refresh causes throttling or a stale loop | EVERYONE with a tab left open | refresh failure rate rises after the timer; identical timestamps or repeated 429/5xx responses | HOT/REBUILD | Exponential backoff and stale cache locally; reduce refresh cadence via the optional control document if distribution grows |
| VSeeBox DNS or remote focus breaks playback | ONE physical box | host-resolution errors, no focused card, or D-pad actions fail while emulator works | REBUILD/device | Settings network diagnostics, visible provider status, and the existing Web/native fallback; require box evidence before changing providers |
| Recommendation regression silently serves poor titles | SOME users | For You is duplicate-heavy, empty after a refresh, or cold-start titles are mislabeled as personalized | REBUILD | Keep the popular fallback, add local feedback, and use the recommender's bounded/deduplicated buckets |

### Remote-control design boundary

If the app ever serves more than a personal sideload, use the existing Worker
as a small fail-open control channel with `schema_version`, `disabled_providers`,
`refresh_interval_ms`, `banner`, and `min_supported_version`. Store the last
known-good document locally, validate its version and bounds, log changes, and
never block startup when the document is unavailable. Provider toggles and
messaging are safe candidates; credentials, signing, and arbitrary code are
not.

## v0.4.111 release and live-verification checkpoint (2026-10-26)

- Discovery and recovery: the Home/Movies/TV browse cycle now refreshes every
  five minutes or from `Refresh picks`; TMDb genre rows rotate pages; For You
  accepts local `More like this` and `Not interested` feedback, deduplicates
  against Continue Watching, and labels cold-start results as `Popular now`.
  BrowseCache persists successful snapshots as a last-known-good fallback and
  Settings exposes feedback/history cleanup plus the remote provider-control
  state.
- Video surfaces: YouTube has local resume and a bounded native-backend race;
  Twitch supports public channel search, recent archives, archive filtering,
  VOD resume, and native HLS VOD playback. Twitch pagination only advertises a
  next-page action when the upstream response includes a usable cursor. Player
  failures expose Retry, Change source, and Back instead of immediately
  abandoning the route.
- Verification: `:app:compileDebugKotlin`, `:app:testDebugUnitTest` (5 tests),
  `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease`, and
  `git diff --check` pass. Read-only Twitch checks returned channel search,
  archive metadata, live/offline status, a playback token, and an HTTP 200 VOD
  manifest. The API-30 `Television_1080p` emulator installed and launched the
  final debug APK with `com.dt.streamz.debug` resumed and no fatal app-process
  marker in the smoke log.
- Release state: versionCode 125 / versionName 0.4.111 is live. Commit
  `7829cb1` is on `main`, tag `v0.4.111` is pushed, and GitHub Actions run
  `40336949397` completed successfully and published the non-draft asset at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.111`. The hosted
  APK is 13,163,716 bytes, package `com.dt.streamz`, versionName `0.4.111`,
  and carries the expected `CN=DT Streamz, O=Personal, L=Local, C=US`
  certificate. Its hosted digest is
  `81142EE711FC6217D960753AD85CA6AFED68180CD2B9D63DA988A1C6561781A1`.
  The physical VSeeBox remains the human gate for D-pad feel, DNS, playback,
  Twitch archive/VOD behavior, and long-session stability. Existing telemetry,
  photos, `.wrangler/`, `_emutest/`, and recovery-file changes remain outside
  the release scope.

### Remaining risk register entries

| Failure | Blast radius | Detection signal | Fix class | Plan B |
|---|---|---|---|---|
| Twitch changes the public GraphQL schema or playback-token hash | EVERYONE using Twitch | channel search/archive or PAT smoke returns errors/empty data | REBUILD/provider boundary | Keep the UI honest, use the normal player recovery controls, and update the adapter; no credentials are stored in the APK |
| Persisted browse snapshot becomes stale for a long outage | EVERYONE browsing during the outage | Settings/provider status or stale copy remains visible while refresh retries fail | HOT/REBUILD | Keep the last-known-good row, expose retry/status, and let the remote control disable a bad provider |
| Local feedback over-suppresses a title | ONE device/profile | For You gets sparse after repeated dismissals | HOT | Clear feedback in Settings and retain the popular fallback |
| VSeeBox-only DNS, remote focus, or decoder failure | ONE physical box | emulator works but the box cannot resolve, focus, or sustain playback | REBUILD/device | Run the physical smoke checklist and capture the title/channel plus player log before changing provider order |

## 2026-10-26 playback-stability checkpoint (v0.4.112 live)

| Failure | Blast radius | Detection signal | Fix class | Plan B |
|---|---|---|---|---|
| Long YouTube VOD stops advancing after it has started | ONE physical box or any affected decoder/network path | Native player position is unchanged for 12 seconds while playback is requested | HOT/recovery | Re-prepare and resume twice; then preserve the position through the existing source fallback and show a recoverable error |
| Live stream loses its advancing position or the device idles the surface | ONE physical box or live provider path | Live position is unchanged for 10 seconds while playback is requested | HOT/recovery | Re-prepare and seek to the live default position twice; keep the screen awake; then show a recoverable error |
| Repeated remote RIGHT moves into the Media3 controller rail | ONE TV remote session | Native player receives D-pad transport keys while the controller owns focus | HOT/input boundary | Consume LEFT/RIGHT/OK/media transport keys at Activity scope and return focus to the player surface |

Release `v0.4.112` implements these mitigations. Build, unit-test, lint,
debug/release assembly, and diff checks pass; GitHub Actions run `40454927838`
uploaded the signed APK. Emulator/device playback and physical remote behavior
remain unverified until the VSeeBox is tested.

## 2026-12-09 APKBox playback resilience checkpoint (v0.4.118 live)

The recent playback regression was not one Android-only defect. The anime
resolver was effectively trusting one short-lived signed HLS route, while the
upstream edge could expire, rate-limit, return 404/429/5xx, or fail its first
segment. Separately, a subtitle/runtime-check failure could leave the Media3
error surface owning focus, and the global catalog could put a blocked generic
TV duplicate ahead of the canonical AniList title. A source that worked a month
ago therefore did not prove that the same route still worked today.

### Completed safeguards

- The native anime resolver admits a route only after a manifest and segment
  probe, keeps up to three verified same-language candidates, and labels backup
  edges explicitly. It never substitutes English for Japanese or vice versa.
- Android playback now performs bounded recovery with backoff, avoids retrying
  the same failed URL, refreshes stale routes, and reports the actual failure
  reason when no candidate survives. Retry, Change source, and Back remain
  focusable for D-pad and controller input.
- HLS subtitle compatibility is enabled for the legacy text formats used by
  the admitted routes, intro chapter metadata is honored for automatic skip,
  and the source picker explains when a requested language is not published.
- Global Search prefers the canonical AniList Tougen Anki Season 2 result when
  the duplicate generic-TV result is also returned. If AniList is unavailable,
  the fallback result is retained instead of silently dropping the title.

### Risk register

| Failure | Blast radius | Detection signal | Fix class | Plan B |
|---|---|---|---|---|
| Signed HLS edge expires or is rate-limited | MANY anime viewers | manifest/segment probe or player reports HTTP 4xx/5xx | HOT | Use another admitted same-language edge, then bounded refresh and a clear source error |
| Resolver/provider contract changes | EVERYONE using that provider | canary returns missing fields, invalid host, or no playable segment | REBUILD | Circuit-break the provider and ship the adapter repair; do not pretend a stale URL is playable |
| Upstream has not published an English dub | ONE title/episode | dub candidate list is empty while sub is admitted | HOT/UI | Say that the dub is not available and keep Japanese + subtitles selectable |
| Subtitle decoder or player runtime rejects a valid route | MANY devices on one decoder/runtime | native player emits a runtime-check or subtitle parse failure | HOT/RESTART | Retry with the compatible renderer and another admitted HLS edge; preserve recovery controls |
| D-pad focus is lost on the error surface | ONE TV/controller session | no focused action or DPAD ENTER does nothing | HOT/input | Explicitly move focus to the error action row and keep Change source available |
| VSeeBox DNS, firmware, remote, or decoder differs from emulator | ONE physical box | emulator passes but the box cannot resolve, focus, or sustain playback | REBUILD/device | Run the physical smoke checklist and capture the box log before changing provider order |

### Provider pool and control boundary

The durable design is an adapter-backed pool of approved, authorized providers,
not a blind list of scraped mirrors. Each candidate must pass a manifest probe,
the first media-segment probe, content-type checks, and language/track checks.
Provider health should use a circuit breaker with cooldown, rate-limit-aware
backoff, short signed-URL TTLs, and per-title/per-episode metrics. A dead route
can then be removed automatically without routing playback into an unrelated
web embed. No provider can auto-create a dub that the rights-holder has not
published.

For a larger distribution, the existing Worker control channel can carry a
small fail-open document with `schema_version`, `disabled_providers`,
`refresh_interval_ms`, `banner`, and `min_supported_version`. The app stores
the last known-good document, validates bounds, and starts normally if the
control document is unavailable. It may disable a failing provider or show a
status message; it must not carry credentials, signing keys, or arbitrary code.

### Verification and handoff

- Source/build: Kotlin compile, unit tests, lint, debug assembly, signed release
  assembly, and diff checks passed after the 0.4.118 version bump.
- Emulator: the patched build has proved global Search -> canonical Tougen
  Anki Season 2 details, Black Clover Season 2 episode 8 English and Japanese
  source selection/native playback, Naruto Shippuden episode 1 native English
  playback, and D-pad navigation through the recovery/source-picker flow.
- Backend: deployment `8ea8e661` contains the verified edge ladder. Production
  endpoint checks can still transiently return 404 during upstream rate-limit
  windows; that is an upstream availability signal, not permission to claim
  universal playback.
- Release: APK commit `666b5c4`, tag `v0.4.118`, and GitHub Actions run
  `48406745675` completed successfully. The non-draft hosted asset is
  `dt-streamz.apk`, package `com.dt.streamz`, versionCode 132, versionName
  `0.4.118`, SHA-256
  `24B264C595D522E649083082A8AEC474D87016469A78698694854821BBD683E4`, and
  certificate `CN=DT Streamz, O=Personal, L=Local, C=US`.
- User-owned gate: a physical VSeeBox must still verify DNS, controller focus,
  English audio, Japanese subtitles, resume, intro skip, and a sustained
  long-session play. Emulator proof does not replace that gate.

### Build, release, and recovery

From the APK repository, run `cmd /c gradlew.bat :app:compileDebugKotlin
:app:testDebugUnitTest :app:lintDebug`, then `cmd /c gradlew.bat
:app:assembleDebug :app:assembleRelease`. Install the debug APK on
`Television_1080p` before publishing. Release only the scoped APK files plus
this document; leave telemetry, photos, Wrangler state, emulator captures, and
other unrelated dirty files untouched. If the provider canary fails after
release, disable that provider through the validated control document or ship
 an adapter repair; do not broaden retries indefinitely.

## 2026-12-10 APKBox VOD buffering checkpoint (v0.4.119 candidate)

The episode 89 report exposed a second failure mode after the route recovery
work: a VOD HLS route can be valid but still be sensitive to a short Wi-Fi or
decoder pause. The live episode 89 route currently publishes one 1080p HLS
variant, so the client cannot create a lower-quality adaptive stream when the
connection briefly falls behind. The earlier watchdog could also re-prepare
while that VOD buffer was still growing, turning a recoverable pause into an
unnecessary reconnect or false source failure. The emulator also logged an
Android audio-buffer underrun and AudioTrack restart during a successful run;
that is a device audio signal, not evidence that the HLS route returned 404.

### Changes in this candidate

- VOD buffering now targets 45 seconds minimum, 180 seconds maximum, 12
  seconds before first playback, and 15 seconds after a rebuffer. This cushions
  short Wi-Fi dips without claiming to increase the available bandwidth.
- The watchdog waits while a VOD buffer has at least 3 seconds ahead and has
  grown within the last 8 seconds. Recovery first seeks inside the retained
  buffer; only the next bounded attempt re-prepares the player at the current
  position.
- VOD seeks use exact seek parameters so resume and recovery do not
  intentionally round to a nearby keyframe. The decoder may still decode from
  an earlier keyframe internally, but the requested presentation position is
  preserved.
- Decoder-stop messages remain distinct from route failures and retain Retry,
  Change source, and Back focus. The error action row explicitly requests TV
  focus after the overlay appears.
- Home and Continue rows have bottom breathing room and ellipsize long titles
  instead of clipping the last row or allowing text to cover adjacent content.

### Verification and handoff

- `:app:assembleDebug` and `:app:lintDebug` passed after the buffering and
  layout changes. The API-30 `Television_1080p` emulator installed the debug
  APK and reached Black Clover episode 89 through Resume -> English Dub ->
  MegaVid HLS.
- The patched player produced a first frame at the resumed position in about
  2.1 seconds. Screenshots at approximately 25, 75, and 95 seconds all showed
  real anime frames; the 75-second and 95-second frame hashes differed, and
  no Media3 fatal error or reconnect overlay appeared. Android logged an
  AudioFlinger/AudioTrack underrun and recovered without the app declaring a
  source failure.
- The source picker exposed separate English Dub and Japanese + Sub choices,
  and the tested English route remained the selected HLS route. This is
  emulator evidence only; it is not physical VSeeBox proof.
- Release: commit `72f5f87` and tag `v0.4.119` are pushed. GitHub Actions run
  `48495400183` completed successfully and published the non-draft asset at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.119`. The hosted
  APK is 13,196,484 bytes, package `com.dt.streamz`, versionCode 133,
  versionName `0.4.119`, and SHA-256
  `605E0C678D4FD8F047752751C20A91C7EEE84992D019D6FD17DA76C9FBF6A976`.
- The physical VSeeBox remains the user-owned gate: episode 89 from both fresh
  start and resume, two to three minutes of sustained playback, English audio,
  Japanese subtitles, intro skip, controller Retry/Change source/Back, and
  long-title rendering on the bottom row. The device must also be checked for
  DNS and firmware-specific decoder behavior.

The long-term mitigation for the single-variant route is provider-side
adaptive packaging or an approved lower-bitrate candidate, not unlimited
client retries. Keep the existing verified-provider ladder and circuit-breaker
boundary; do not add untested mirrors merely to hide a provider outage.

## 2026-12-12 APKBox seek and intro checkpoint (v0.4.120)

The latest Black Clover report has two different signals. A fresh API-30
emulator soak of the current v0.4.119 player reached episode 89 at its resumed
position in about 2.8 seconds and then ran for roughly 60 seconds without a
second position discontinuity, fatal error, or reconnect overlay. That rules out
an app-generated periodic seek in this sample, but it cannot rule out a provider
HLS timestamp correction, a segment discontinuity, Wi-Fi loss, or a
device-specific decoder jump on the VSeeBox. The existing exact-seek and deep
VOD-buffer safeguards remain in place for those paths.

### Changes in this candidate

- A single LEFT/RIGHT tap remains an exact 10-second seek. Holding the D-pad
  button now consumes Android TV repeat events at a bounded 220 ms cadence, so
  an intro can be crossed with one deliberate hold instead of repeated taps.
- AniList metadata now carries MAL id and runtime when available. Native anime
  sources keep any verified provider chapter first; when none is supplied, a
  short, optional AniSkip opening lookup can attach a verified opening range to
  the source. A timeout or no-match is non-fatal and leaves normal manual seek
  available; the app never guesses a title-wide timestamp.
- Opening metadata is cached per title and episode, and the fallback MAL lookup
  has its own short HTTP budget so it cannot become a playback dependency.

### Verification and handoff

- Verified: Kotlin compile, unit tests, lint, debug/release assembly, and
  release APK installation/cold launch on the API-30 TV emulator. The installed
  release reports versionCode 134 and versionName 0.4.120.
- Verified in the debug candidate: Black Clover episode 89 resolved an opening
  marker; a held RIGHT generated multiple +10-second discontinuities; and a
  subsequent 45-second playback soak produced no app-generated discontinuity,
  fatal player error, reconnect overlay, or AudioTrack underrun.
- Verified live release: commit `c470567`, tag `v0.4.120`, and GitHub Actions
  run `48983667764` completed successfully. The non-draft GitHub release hosts
  `dt-streamz.apk` (13,196,484 bytes), SHA-256
  `15d717a2f9476bb0676e4c35f24f9745545de54386f857b45b408bfe1444de9e`, with
  package `com.dt.streamz`, versionCode 134, and versionName 0.4.120.
- User-owned gate: a physical VSeeBox must still verify episode 89 for several
  minutes from fresh start and resume, a held RIGHT/LEFT seek, English audio,
  Japanese subtitles, intro behavior, and Retry/Change source/Back focus. A
  clean emulator soak does not prove provider or box-specific segment timing.

## 2026-12-13 Twitch tab reliability checkpoint (v0.4.121 candidate)

The Twitch tab already had the core browse and playback path, but two failure
classes were being hidden: a search/archive timeout or changed GraphQL response
looked exactly like a valid empty result, and a long TV page could leave archive
cards or their controls below the clipped viewport. The native player already
provided VOD resume, real HLS seeking, and a full-screen video surface; live
chat was the only Twitch-specific surface reducing that video area.

### Changes in this candidate

- Added typed Twitch success/failure results for channel search, archive pages,
  live/VOD playback-token resolution, HTTP status, network timeout, GraphQL
  error, and response-schema failure. The UI now shows the exact safe reason
  and a D-pad reachable Retry action instead of silently saying "no channels"
  or "no broadcasts".
- Added a bounded 10-second catalog request budget and 12-second playback route
  budget. Cancellation is rethrown so leaving the screen does not leave a
  background request mutating old UI state.
- Made the Twitch tab vertically scrollable, gives the search action an initial
  focus target, and increased VOD card height/ellipsized titles so Resume,
  title, date, and duration remain visible on the bottom row.
- Added a live-player options action to switch between the chat layout and
  full-width video. VODs continue to use the full native player without the
  live chat panel. The direct native route avoids a web iframe ad layer, but
  server-side ads or stitched HLS content remain provider-controlled.
- Live chat now exposes Connecting, Connected/no messages, Reconnecting, and
  Disconnected states. An empty chat column is no longer ambiguous during an
  IRC reconnect.

### Verification and handoff

- Verified before release work: `:app:compileDebugKotlin`,
  `:app:testDebugUnitTest`, and `:app:lintDebug` passed after the Twitch
  changes. The candidate version is 0.4.121/versionCode 135.
- Host read-only canaries on 2026-12-13 returned HTTP 200 with data for Twitch
  live-status, channel search, archive pagination, a playback token, and a VOD
  Usher manifest. Token values were not recorded. This proves the current
  upstream route responds from this development PC, not that every channel or
  VSeeBox network will remain healthy.
- Emulator install and TV-controller smoke are still required for this
  candidate. Physical VSeeBox testing remains the release-quality gate for
  search keyboard focus, archive scrolling, opening a VOD, resume, held
  LEFT/RIGHT seek, live chat/fullscreen toggle, and player error buttons.
  The API-30 `Television_1080p` AVD could not start on this PC because the
  emulator reported insufficient disk space; no files were deleted to force
  the check.

### Risk register

| Risk | Detection | Containment | Recovery class |
| --- | --- | --- | --- |
| Twitch private GraphQL operation or persisted playback hash changes | Typed GraphQL/schema failure and adapter logs | Show exact provider error with Retry; ship a reviewed adapter update | REBUILD |
| Twitch HTTP 429 or transient 5xx/network outage | HTTP/network-specific user message | Bounded request budget and user retry; do not retry forever | RESTART |
| HLS segment/decoder or box-specific playback failure | Media3 error code remains visible in the native overlay | Retry, Change source when supplied, Back; keep focus released to Compose | RESTART |
| Chat column makes live video too narrow | Explicit Fullscreen video action in the D-pad options panel | Hide chat without leaving the player | HOT |
| Provider-side ad stitching or stream policy changes | HLS/Media3 behavior differs from the manifest canary | Do not promise absolute ad-free playback; treat provider behavior as external | REBUILD |

### v0.4.121 release evidence

- Released: commit `c6aa023`, tag `v0.4.121`, and GitHub Actions run
  `49202788482` completed successfully.
- Published release: https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.121
  is non-draft and non-prerelease. Its `dt-streamz.apk` asset is uploaded at
  13,212,868 bytes with GitHub's reported SHA-256
  `dfc2f2987711e27b3d39bfb2a288eebbacdab613662c9148d1ce1f6999d4598a`.
- The local release candidate was checked as package `com.dt.streamz`,
  versionCode 135, versionName 0.4.121, with local SHA-256
  `6CA2996A83F8BE8BEC4A93EC4502482B87A353BA502222ED0A01F04B7958D75F`.
  The hosted asset has the same size; a byte-for-byte local download check
  could not complete because this PC's C: drive ran out of space. No user
  files were deleted to force the check.
- Emulator acceptance remains open: the API-30 `Television_1080p` AVD still
  reports insufficient disk space, so no emulator install/controller smoke
  proof exists for this release. Physical VSeeBox verification is still owed
  for Twitch search keyboard focus, archive scrolling, VOD resume/seek, live
  chat/fullscreen, and player error-button focus.

## 2026-12-14 Anime repeated-rebuffer recovery and user override (released v0.4.122)

The long player watchdog already recovered a route after roughly twelve
seconds of total non-progress. That did not catch a route which repeatedly
rebuffered for short periods while still advancing the playhead, which matches
the freezes and one-to-two-second skips reported during Black Clover playback.

### Changes in this release

- Added a bounded `PlaybackRebufferTracker` for one native player source. After
  the player has reached `READY`, three real `BUFFERING` transitions inside
  forty-five seconds open a recovery choice rather than forcing a source
  change. A route can still be annoying but watchable, and the viewer decides
  whether to stay on it.
- Intentional D-pad/intro seeks suppress the signal briefly, so skipping an
  opening cannot trigger an unnecessary source change.
- The recovery choice is a controller-focused Compose overlay with `Keep
  watching`, `Retry`, `Try same language`, `Change source` when available, and
  `Back`. The native `PlayerView` releases focus before the first action is
  requested, and the Activity lets D-pad events reach the overlay while it is
  open. `Keep watching` suppresses further short-rebuffer prompts for the
  current URL/retry instance without disabling the long no-progress watchdog.
- If the viewer chooses `Try same language`, the existing `onPlaybackError`
  route callback selects an already-admitted backup with the same
  English/Japanese audio mode, keeps the current position, and remains subject
  to the existing bounded recovery attempts. No untested mirror and no
  unlimited retry loop were added.
- If no same-language candidate exists, recovery makes bounded fresh provider
  requests on its limited recovery attempts, still in the same audio mode,
  rather than silently switching Dub to Sub or vice versa. If those also fail,
  the player retains the exact safe
  reason, offers Retry and Back, and exposes Change source when another manual
  source choice exists.
- If no route callback exists, the player now exposes a direct repeated-buffer
  message instead of leaving the user on a silent black screen.

### v0.4.122 release evidence

- Released from commit `8f7456e`, tag `v0.4.122`, through GitHub Actions run
  `49412419660` (job `152091006222`). The workflow completed successfully,
  including the signed release build and upload.
- Published release:
  https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.122 is non-draft
  and non-prerelease. Its hosted `dt-streamz.apk` asset is 13,212,868 bytes
  with GitHub's reported SHA-256
  `5b571ffded3d5de6be8ff4473677223a5bb8e5332d52be31ab60fb13033fe1a5`.
- The local release build used for emulator smoke was 13,212,868 bytes with
  SHA-256
  `17A1EA9650447CB800EFED1A6E5F4EF1334213F5E68E2F42A1B0D50588F0C01E`.
  The hosted release digest is the canonical download identity; the local and
  hosted files were not asserted byte-for-byte identical.
- Remote `main` and tag `v0.4.122` both resolve to `8f7456e`. The configured
  origin redirects from the former repository location to `MaxxTopia/dt-streamz`.
- The local APK installed as `com.dt.streamz` versionCode 136/versionName
  0.4.122, accepted D-pad input, exposed 19 focusable UI nodes, and produced no
  fatal app exception in the smoke log. This is emulator evidence only.

### Verification and handoff

- Passed in the isolated worktree: `:app:testDebugUnitTest`,
  `:app:compileDebugKotlin`, `:app:lintDebug`, `:app:assembleDebug`, and
  `:app:assembleRelease` (`BUILD SUCCESSFUL`; the new tracker tests were
  included). `git diff --check` also passed.
- After the user-choice change, the same unit-test, compile, lint, and signed
  release-assembly gate passed again. The versioned v0.4.122 release build is
  recorded above; the earlier 0.4.121 candidate hash is retained only as
  historical evidence below.
- The superseded failover-only build artifacts were: debug APK SHA-256
  `C54A5AA5CA80A7255B46D1BA34457675F78517580726B7AA2B0D35094128AE34` and
  release APK SHA-256
  `AF86679325515B638FCD0D5768A5BE84B89C0923EA6791CA4D024D3274E6C828`.
- The existing `Television_1080p` AVD was the only installed AVD; no duplicate
  emulator was created or deleted. The release APK installed as
  `com.dt.streamz` versionCode 136/versionName 0.4.122, launched into
  `MainActivity`, accepted D-pad input, exposed 19 focusable UI nodes, and
  produced no app fatal exception in the smoke log.
- The final rebuilt release was reinstalled over that same package and passed
  the same launch, D-pad, 19-focusable-node, and no-fatal-exception smoke.
- Provider playback and physical VSeeBox proof remain open. Emulator launch
  and controller wiring do not prove that the provider delivers Black Clover
  episode 94 segments reliably on the box.
- User-owned gate: on the next install, play Black Clover season 1 episode 94
  in English from a fresh start and Resume, hold RIGHT across the intro, then
  watch at least five minutes. Expected behavior is no source switch for a
  normal seek, same-language recovery after a clustered rebuffer, preserved
  position, and an actionable message if all admitted edges fail.

### Risk register

| Risk | Detection | Containment | Recovery class |
| --- | --- | --- | --- |
| Anime HLS edge repeatedly rebuffers but still advances | Three post-READY `BUFFERING` transitions in 45 seconds, excluding intentional seeks | Let the viewer keep watching or explicitly try a same-language route; preserve position either way | HOT/UI |
| All same-language edges are unhealthy | Existing bounded recovery attempts are exhausted or every candidate fails probing | Show the provider/player reason and keep Retry, Change source, and Back focusable | REBUILD |
| Provider publishes only one high-bitrate rendition | Route probe succeeds but the TV still buffers on sustained playback | Do not pretend failover changes bitrate; add an approved adaptive/lower-bitrate provider route separately | REBUILD |

## 2026-12-17 Playback startup, anime admission, and seek responsiveness (released v0.4.123)

This pass addressed the new playback reports independently of the earlier
rebuffer-failover release. The live anime response for Black Clover episode 107
was returning a playable `megavid.buzz` source, but the Android resolver rejected
that host before relay and segment probing. Movie/TV routes continue to use the
native resolver first and the existing direct embed fallbacks when the upstream
provider is paused or unavailable.

### Changes in this release

- Admitted `megavid.buzz` to the narrow native media-host allowlist. HTTPS,
  HLS-shape, relay, playlist, and first-segment checks still gate admission; no
  arbitrary page or host allowlist was added.
- Added a bounded WebView startup audio pass that clears HTML5 `muted`, sets
  volume to 1, and clicks only explicit startup controls such as Unmute or
  Turn sound on. It runs only during startup and does not prevent a viewer from
  muting playback later. YouTube's wrapper also requests unmuted playback on
  ready, play/pause, and next-video transitions.
- Made native ExoPlayer's initial volume explicit at 1.0 and reduced the VOD
  start-after-seek gate from 12/15 seconds to 6/8 seconds while retaining the
  45-second minimum VOD buffer and existing stall/rebuffer recovery.
- Preserved the existing unsafe-content and ad/verification protections. The
  app does not bypass an explicit-content safety block or instruct users to
  defeat a provider's ad/verification gate; those routes remain unavailable
  with a reason rather than becoming an unbounded retry loop.

### Verification and release evidence

- Passed in the isolated worktree: `:app:testDebugUnitTest`, `:app:lintDebug`,
  `:app:assembleDebug`, `:app:assembleRelease`, and `git diff --check`.
- Local signed release APK: package `com.dt.streamz`, versionCode 137,
  versionName 0.4.123, size 13,212,984 bytes, SHA-256
  `15B9CF51BFD16D943016F6FB194C0B7E89A2F6436BB52EFE4EB3CBB29961009B`.
- Released commit `e194d9b`, tag `v0.4.123`, through GitHub Actions run
  `50194421507` (job `154799662580`). The run completed successfully.
- Published release:
  https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.123 is non-draft
  and non-prerelease. Its `dt-streamz.apk` asset is uploaded at 13,212,868
  bytes with GitHub's reported SHA-256
  `350a21a80fa066b0f0f9a5d2e132fbc027ee196a0846a0e85e99b2082462d9a6`.
- Read-only source canaries from this PC returned HTTP 200 for Black Clover
  episode 107's Gogo anime response; it exposed `megavid.buzz` and
  `megacloud.animanga.fun`, and the first source's relay returned an HLS
  playlist with HTTP 200. Grey's Anatomy direct VidLink and VidSrc pages also
  returned HTTP 200. Page/playlist status is not proof of sustained video,
  audio, subtitle, or physical-box playback.
- No emulator or physical VSeeBox was connected for this release. Emulator
  installation, D-pad focus, audible startup, Black Clover episode 107
  sustained playback, 10-second seek latency, Grey's Anatomy playback, and
  the user's remote remain Diggy-owned acceptance gates.

### Follow-up gate

Install the published APK on the box, play Black Clover episode 107 in English
from a fresh start and after Resume, hold RIGHT across the intro, and confirm
that audio starts audible, a seek resumes within the shorter start gate, and
the playhead does not show unexplained discontinuities. Then test one Grey's
Anatomy episode through the native/direct fallback path. If a title is still
blocked by explicit-content safety or a provider's ad/verification gate, the
player should state that reason rather than attempting to bypass it.

## 2026-12-17 The Drop: A Snowfall Saga catalog addition (released v0.4.124)

This pass adds the canonical series identity for The Drop: A Snowfall Saga to
the TV catalog. The entry uses IMDb `tt36210894`, which resolves to TMDb TV
`304842`; the existing TVMaze episode lookup then supplies the released Season
1 episode metadata. No empty or unreleased season was fabricated.

### Changes in this release

- Added The Drop: A Snowfall Saga to `VidSrcProvider`'s curated TV catalog with
  its TMDb poster and Drama/Crime/Music genres.
- Confirmed the eight Season 1 episodes are surfaced with their titles:
  Click Pop, Street Matrix, Family Matters, The Big Push, Homecoming, Exit
  Wounds, Blood In, Blood Out, and Hercules.
- Bumped the Android release to versionCode 138/versionName 0.4.124.

### Verification and release evidence

- Passed in the isolated worktree: `:app:compileDebugKotlin`,
  `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`,
  `:app:assembleRelease`, `git diff --check`, shipped-script ASCII check, and
  APK v2 signature verification.
- The `Television_1080p` API-30 emulator installed the debug build, accepted
  D-pad navigation to TV search, opened the canonical title, and displayed all
  eight named episodes. Episodes 1 and 2 loaded the Vidlink fallback in the
  in-app player; episode 1 reached a real video frame and episode 2 confirmed
  its distinct S1E2 video surface.
- Read-only route canaries returned HTTP 200 for both Vidlink and Vidsrc for
  every Season 1 episode (1 through 8). These are route/page checks, not proof
  of uninterrupted audio, subtitles, or physical-box playback.
- The native VidNest resolver returned a temporary provider-rate-limited 403
  during the canary. The app continued through its existing Vidlink/Vidsrc
  fallback chain; this can increase startup time while the native resolver is
  unhealthy but did not prevent the tested episode from playing.
- Released commit `4790830`, tag `v0.4.124`, through GitHub Actions run
  `50236360922` (job `154938228508`), which completed successfully.
- Published release:
  https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.124 is non-draft
  and non-prerelease. Its `dt-streamz.apk` asset is 13,212,868 bytes with
  hosted SHA-256
  `80a10a5ad7d1159d666aeb0642bd91d7a129d684ba3b5605da4caabb2313dec1`.

### Follow-up gate

Install the published APK on the physical VSeeBox and test all eight episodes,
including Resume and controller navigation. Confirm that the user can endure
normal buffering without being ejected, and capture the exact episode/source
if the native rate-limit fallback takes too long or any provider returns a
playback error. Physical-box playback, audio/subtitle selection, and remote
focus remain Diggy-owned acceptance gates; the emulator does not prove them.

## 2026-12-18 Minimum playable duration admission (working tree)

This pass addresses the report that a movie route opened a one-minute preview
instead of the full title. The app now treats a finite, on-demand source under
five minutes as an unusable preview, walks to the next ordered same-language
source when one exists, and surfaces the exact measured duration when the
candidate chain is exhausted. Live streams and provider routes that do not
expose a duration remain eligible; rejecting an unknown duration would break
legitimate live or opaque cross-origin playback.

### Changes

- Added one shared five-minute policy and exact `m:ss` failure message for
  native Media3 routes and WebView routes whose HTML5 media element exposes a
  duration.
- Native preview rejection stops the player before playback and hands the
  route reason through the existing fallback chain, so Retry/Back/Choose
  server remain reachable instead of a dead player retaining focus.
- WebView probing now preserves the readable media duration alongside its
  existing media/player signal and checks it before accepting a mirror. The
  last rejected duration is retained across mirror advances for a useful
  exhausted-chain message.
- The WebView probe still cannot inspect a cross-origin iframe's internal
  `video.duration`; those providers remain an explicit unknown-duration gate,
  not a false claim that every opaque preview has been blocked.

### Verification and release state

- Passed in the isolated worktree: `:app:testDebugUnitTest`,
  `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease`, and
  `git diff --check`. Existing Media3/WebView deprecation warnings remain;
  no new lint errors were reported.
- Installed the debug APK on the API-30 `Television_1080p` emulator and
  launched `com.dt.streamz.debug/com.dt.streamz.MainActivity` successfully
  with no fatal app exception in the sampled logcat. No playback provider test
  was claimed from this launch check.
- Release state: local working-tree change based on released v0.4.124.
  Version, commit, tag, push, deployment, and publication were intentionally
  not changed. The physical VSeeBox still needs the user-owned acceptance
  test for a real provider preview, source fallback, and controller focus.

## Working checkpoint: Black Clover Season 2 episodes 11-12 (2026-12-26)

- Scope: fix the new-season episode-specific playback regression. The catalog
  already exposes all 12 episodes; episodes 11 and 12 are the affected entries.
- Evidence: the live VidNest route returns no verified source for English Dub
  on both episodes, while the Japanese/Sub route returns a real HLS source.
  The Anisrc pages for both Dub episodes return HTTP 200 but explicitly contain
  `sources:[]` and `Video not available right now.` The app currently creates
  an Anisrc Dub route unconditionally, so the picker sends viewers into that
  known-empty page.
- Before the fix, v0.4.128-debug on the existing API-30 TV emulator showed the
  bad English-Dub page for episode 11. After the fix, the source picker for
  both episodes 11 and 12 showed only Japanese + Sub routes and the explicit
  English-Dub-unavailable message; no known-empty Dub route was listed.
- Runtime check after the fix: episode 11 opened the native HLS player. Episode
  12 produced a native first frame, then the existing failover moved to the
  Anisrc player, which reported `play confirmed`. That proves both affected
  episodes can reach a playable route and that failover remains usable; it does
  not claim uninterrupted long-watch quality from the emulator.
- Decision: add a bounded Anisrc page preflight that removes a route only when
  the page explicitly reports an empty source list. Preserve the route if the
  page is temporarily unreachable, so a transient network failure does not
  destroy a useful fallback. Keep the existing native providers and D-pad
  source-picker architecture.
- Verification after implementation: `:app:testDebugUnitTest`,
  `:app:lintDebug`, `:app:assembleDebug`, and `:app:assembleRelease` all passed;
  `git diff --check` passed apart from the pre-existing Windows line-ending
  warning on the dirty root `build.gradle.kts`.
- Release state: v0.4.129 is committed as `e2af514`, tagged `v0.4.129`, pushed
  to `main`, and published by GitHub Actions run `51889261030`. The public
  release is non-draft/non-prerelease at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.129`.
- The hosted `dt-streamz.apk` asset is package `com.dt.streamz`, versionCode
  `143`, versionName `0.4.129`, and SHA-256
  `9b5c342e4e4d5f62effc5a37f53eb50f9d32df954d84162579f579d7dc53e832`.
- The root `build.gradle.kts` line-ending-only change remains untouched and
  unstaged; it is not part of v0.4.129.
- Remaining gate: physical VSeeBox playback, SuperBox remote navigation, and a
  longer watch of episodes 11 and 12 are still Diggy-owned acceptance tests.
- Next action: install v0.4.129 on the physical VSeeBox and test episodes 11
  and 12 with the remote. Confirm that the unavailable-dub message is clear,
  Japanese + Sub starts, and Retry / Change source / Back retain focus during
  a provider failure.

### Best next move

Install this debug build on the physical VSeeBox and open the reported
Spider-Man route. Confirm that a one-minute source is skipped, a five-minute
or longer source can play, and an exhausted chain says exactly why. If the
provider hides duration behind a cross-origin iframe, capture the title and
source label; that is the remaining evidence needed for a provider-specific
admission rule rather than guessing from URL or content length.

## 2026-12-18 ISP visibility and paused recommendation learning (working tree)

The user clarified that the privacy question concerns the internet service
provider, not the streaming source. Normal HTTPS generally keeps exact title,
episode, search text, and media contents out of the ISP's view. The ISP can
still see the app's public connection IP, destination domains/IPs, timing, and
traffic volume; DNS configuration and any non-HTTPS provider route can expose
more, and traffic patterns can sometimes allow an inference. A VPN moves the
destination visibility from the ISP to the VPN operator and may add buffering;
it is not an in-app guarantee.

The app's recommendation signals remain local and account-free, but derived
recommendation searches still travel to providers like normal searches. Added
the TV-friendly Settings toggle `Pause For You learning`. While enabled, new
movie/show/anime searches and watches no longer update the cross-app For You
profile, and YouTube searches/watches no longer update the YouTube profile.
Existing learned data remains intact, and YouTube local Continue Watching/resume
state continues to work while learning is paused. The explicit global
`Personalized recommendations` switch and `Clear what the app has learned`
remain unchanged.

### Verification and release state

- Passed in the isolated worktree after the privacy change:
  `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`,
  `:app:assembleRelease`, and `git diff --check`.
- The debug APK was rebuilt successfully. The API-30 emulator showed the new
  Settings row, accepted a toggle to ON, displayed the paused-learning copy,
  and was restored to OFF. This is emulator UI proof only; the toggle has not
  been physically exercised with the VSeeBox remote yet.
- Release state: local working-tree change based on released v0.4.124.
  No version bump, commit, tag, push, deployment, or publication was made for
  this pass.

### Best next move

Install the rebuilt debug APK on the physical VSeeBox, navigate to Settings
with the remote, toggle `Pause For You learning` on, watch a one-off title,
return to Settings, and confirm the toggle remains on and Continue Watching
still resumes. Separately, verify the exact provider route schemes if a
stronger ISP privacy guarantee is needed; the app cannot hide destination
domains from an ISP without a VPN or equivalent network layer.

## 2026-12-18 Search-only catalog visibility (working tree)

The catalog now treats sensitive or low-confidence movie/show titles as
search-only records. They are omitted from Home, the hero, For You, curated
and provider browse rows, Genres, and Random Pick. An explicit search can
surface one only when the query is an exact or close multi-word title match;
one broad word such as "bikini" or "girls" is not enough. Type-ahead labels
use the same gate. The policy is shared at the search and UI boundaries so a
stale provider response cannot leak the record into a discovery shelf.

This is a discovery/privacy boundary, not a playback admission bypass. A
search-only result still needs the normal canonical identity, duration, route,
and playable-source checks. Titles that have no trusted playable identity are
not hard-coded into the app merely to make search look fuller, and no provider
popups or redirects are opened by the check.

### Verification and release state

- Added `CatalogVisibility` plus unit coverage for sensitive-title hiding,
  close-wording search admission, broad-query rejection, type-ahead filtering,
  and ordinary-title pass-through.
- Passed in the isolated worktree after this change:
  `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`,
  `:app:assembleRelease`, and `git diff --check`.
- Local APKs were rebuilt in both debug and release variants. No emulator,
  physical VSeeBox, or SuperBox remote acceptance was claimed for this UI
  policy pass.
- Release state: local working-tree change based on released v0.4.124. No
  version bump, commit, tag, push, deployment, or publication was made.

### Best next move

Install the debug APK on the emulator or physical box and verify that Home and
For You do not show the search-only shelf, that a broad one-word query stays
clean, and that an exact/close title query keeps D-pad focus and opens only a
provider-backed playable result. If a title appears only as an unplayable
preview or redirect page, keep it hidden and fix the provider identity rather
than weakening this gate.

## 2026-12-18 Search-only title and blocker emulator acceptance (working tree)

The screenshot-title classifier was broadened to cover the additional
low-confidence/adult-looking records, including `bikini` as a broad search
signal plus Hypnotika, Cinderella's Hot Night, Dirty Blondes from Beyond,
Bikini Royale, Bikini Jones and the Temple of Eros, Atomic Hotel Erotica,
Lolita from Interstellar Space, and Bikini Bowl-O-Rama. A broad `bikini`
search now returns no results in the app, while the close query `bikini jones`
still surfaces its matching search-only record. This keeps the titles out of
Home/For You/browse shelves without making a close, intentional search look
broken.

Read-only metadata checks found canonical IMDb/TMDb identities and runtimes
of 46–82 minutes for those eight records; each passed the five-minute policy
and TMDb's non-adult metadata flag. The provider wrapper pages returned HTTP
200 for the checked VidLink/VidSrc URLs, but that proves page reachability only,
not media, audio, subtitle, or sustained-playback availability.

The API-30 Android TV emulator was reinstalled in place with the rebuilt debug
APK while preserving app data. With `Block ads in player` ON and 3,565 hosts
loaded, the `Bikini Jones and the Temple of Eros` player test tried both
mirrors. VidNest returned 403 responses; the VidLink/VidSrc pages loaded but
reported `Media not found`, so the app correctly stopped with an exact
"none of the mirrors delivered video" reason and identified the two exhausted
mirrors. The provider's extension-promotion prompt was never accepted or
clicked. No title was marked playable from this test.

The error overlay was hardened with an opaque pointer-event guard so stray
air-mouse clicks cannot reach the failed WebView underneath while the error
screen is visible. After reinstalling the patched APK, D-pad focus moved across
Choose server -> Retry -> Back, and Enter on Back returned to the title details
screen with Resume still available. This is emulator proof; the physical
VSeeBox/SuperBox remote and a genuinely working provider source still need
user-owned acceptance.

### Verification and release state

- Passed in the isolated worktree after the classifier and overlay changes:
  `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, and
  `git diff --check`.
- Installed debug APK SHA-256 was recorded as
  `6BCFFAD59372DBE94C5274AA4CAB3773D504F1EB51A1687FD7DD7FFCC013C2F1`.
- No popups, redirect prompts, anti-adblock pages, or provider verification
  gates were bypassed. No release version bump, commit, tag, push, deployment,
  or publication was made.

### Best next move

Keep these records search-only until a provider supplies a verified, sustained
stream with the required audio/subtitle behavior. For a live release, first
repeat the same error-overlay focus test on the physical box, then test a
known-good title for startup, seek, pause/resume, and controller input. A 200
 wrapper response alone is not enough to promote a title to playable.

## 2026-12-18 Shared movie/TV incident fail-closed guard (working tree)

The live approved movie/TV resolver was still unavailable during the follow-up
test. The gateway returned incident responses including `provider_rate_limited`
over HTTP 403 and `provider_playback_paused` over HTTP 503; the provider-health
endpoint reported the route set down with 0 of 7 approved routes available and
the shared `vidnest-resolver-egress` failure domain. This means the checked
titles still have no verified playable source at this time.

The resolver now recognizes those incident codes from the response body even
when the HTTP status is not 503, preserves the safe retry explanation, and
reports the shared pause to the caller. `VidSrcProvider` suppresses its
unverified VidLink/VidSrc wrapper fallback during that shared incident, so the
app does not send the user into a broken ad/extension page while the approved
route is down. Ordinary provider misses still use the existing guarded fallback
behavior. No provider anti-adblock, verification wall, redirect, or direct
fallback was bypassed.

### Verification and release state

- Passed after the guard change: `:app:testDebugUnitTest`, `:app:lintDebug`,
  `:app:assembleDebug`, and `git diff --check`.
- Reinstalled the debug APK on the API-30 Android TV emulator. Its SHA-256 is
  `3CCE5100B85851701B38D21144C22DC25FC5AE55C099812F6579776CBA823216`.
- Emulator proof: searching for and opening `Bikini Jones and the Temple of
  Eros`, then selecting Resume, logged the live `provider_rate_limited` HTTP
  403, showed the exact retry reason through the app error path, stayed out of
  WebView, and did not launch an unsafe wrapper. The details screen remained
  usable; no popup was clicked.
- This proves the app-side outage handling, not title playback. Physical
  VSeeBox/SuperBox remote acceptance, provider recovery, and a sustained media
  test remain outstanding. No release version bump, commit, tag, push,
  deployment, or publication was made.

### Best next move

Wait for an approved provider route to recover, then retest each requested
title for actual media, audio/subtitles, startup, seek, and sustained
playback. Only after a known-good source passes those checks should the debug
behavior be promoted to a release build.

## 2026-12-18 FlixHQ native candidate (working tree)

The Android native movie/TV resolver now includes `flixhq` as an additional
candidate after the existing documented VidNest provider ladder. The web
backend already defines this provider contract, so the Android client sends
the normal `server=flixhq` request through the existing authorized resolver
instead of inventing a direct media URL or scraping a public mirror.

Blue VOD was not duplicated as another provider entry: in this product it is
the existing VidNest `lamda`/Ophim route. Adding another label for the same
gateway would not create a second failure domain and could make recovery look
healthier than it is. Likewise, this change does not claim that FlixHQ is an
independent resolver; it remains behind the shared VidNest gateway until an
official independent backend contract is available.

The existing safeguards remain in front of the new candidate: language
admission, HTTPS/media-host allowlisting, HLS validation, relay playlist and
segment probing, the bounded provider budget, and the shared incident
fail-closed guard. If the shared gateway is paused or rate-limited, the app
keeps the exact retry explanation and does not fall through to an unverified
WebView wrapper.

### Verification and release state

- Passed in the isolated worktree: `:app:testDebugUnitTest`,
  `:app:assembleDebug`, `:app:assembleRelease`, release `lintVital`, and
  `git diff --check`.
- Standalone `:app:lintDebug` did not produce a lint finding; its Gradle daemon
  was killed during `lintAnalyzeDebug` by host memory pressure. This remains a
  tooling/resource gate, not a reported source violation.
- The new candidate has not been promoted as playable: the earlier live
  provider incident affected the shared resolver, so no native FlixHQ media,
  audio/subtitle behavior, or sustained playback can be claimed yet.
- No version bump, commit, tag, push, deployment, or publication was made.

### Best next move

When the shared resolver recovers, run an Android-TV native canary for one
known-good movie and one TV episode through `server=flixhq`. Confirm actual
media frames, advancing playhead, requested language/subtitles, seek, and
sustained playback before moving FlixHQ earlier in the ladder. If true
failure-domain isolation is wanted next, add an official independent resolver
adapter/gateway rather than another alias into VidNest.

## 2026-12-18 Responsive native VOD seeking (working tree)

The native player was using exact seeking for every remote jump and required
six seconds of media before resuming after a user seek. On a weak or busy TV
box, that made the user's 10-second D-pad skip look frozen while Media3 waited
for the seek gate. The player now uses a three-second user-action/start gate
while retaining the deeper VOD buffer and eight-second post-rebuffer cushion.
This reduces seek latency without weakening the normal short-network-dip
protection.

Remote LEFT/RIGHT skips temporarily use Media3's nearest-sync seek so decoding
can begin from a nearby keyframe, then restore exact seeking immediately. This
fast path is limited to explicit remote skips; resume positions and verified
intro-marker seeks continue to use exact positioning so they do not silently
inherit the faster, approximate mode.

The separate-resolver-client proposal was intentionally not implemented. This
pass stays inside the existing shared playback architecture as requested.

### Verification and release state

- Passed in the isolated worktree: `:app:testDebugUnitTest`, `:app:lintDebug`,
  `:app:assembleDebug`, `:app:assembleRelease`, release `lintVital`, and
  `git diff --check`.
- Installed the rebuilt debug APK on the existing API-30 `Television_1080p`
  emulator and launched `com.dt.streamz.debug/com.dt.streamz.MainActivity`;
  no sampled fatal app exception was present in logcat.
- This is source/build/emulator smoke proof, not proof of better real-stream
  seek feel. Provider availability, sustained playback, network conditions,
  and VSeeBox/SuperBox remote acceptance remain Diggy-owned gates.
- No version bump, commit, tag, push, deployment, or publication was made.

### Best next move

On the physical box, use a known-good VOD and hold RIGHT for five repeat ticks.
Confirm the player resumes within roughly three seconds after the jump and
that the playhead lands within the provider's normal keyframe tolerance. Then
watch long enough to confirm the lower seek gate did not increase ordinary
rebuffering. If it does, tune the three-second user-action gate separately
from the post-rebuffer cushion rather than reducing both.
## 2026-12-19 v0.4.125 published

The accumulated playback-resilience work was released as v0.4.125. The
release commit is `00f243c` with versionCode 139/versionName 0.4.125. It
includes the native VOD seek-gate reduction and nearest-sync remote skip fast
path, the existing short-preview admission and exact failure reasons, the
controller-focus/error-overlay hardening, and the other app changes already
recorded above. The separate-resolver-client proposal remains intentionally
out of scope.

### Release evidence

- Local gates passed before publication: `:app:testDebugUnitTest`,
  `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease`,
  release `lintVital`, `git diff --check`, and the shipped-script ASCII check.
- The versioned debug APK installed on the existing API-30
  `Television_1080p` emulator. `com.dt.streamz.debug` versionCode 139 was
  resumed at `com.dt.streamz.MainActivity`; no sampled fatal app exception
  appeared in launch logcat.
- `main` and tag `v0.4.125` were pushed. GitHub Actions run `50425294257`
  completed successfully and published the non-draft, non-prerelease
  `dt-streamz.apk` asset at the `MaxxTopia/dt-streamz` release page. GitHub's
  recorded asset digest is
  `sha256:3ec9db99db8475869e1326ad37fdd99a82d2575fb679c5b2ac0bead3ceb978b4`.
- GitHub moved the repository from the old `dtman-gif/dt-streamz` location to
  `MaxxTopia/dt-streamz` while preserving redirects. The old updater API URL
  returned v0.4.125 through that redirect, so no updater change was made in
  this release.

### Remaining acceptance gate

This is source/build/emulator/release proof, not physical-box proof. Diggy
still needs to install v0.4.125 on the VSeeBox/SuperBox and test a known-good
VOD with repeated LEFT/RIGHT, pause/resume, and a long watch. Provider
availability, Wi-Fi/DNS behavior, actual seek feel, audio/subtitles, and
sustained playback remain device-owned checks.

## 2026-12-19 Post-start anime failover regression (v0.4.126)

The Black Clover episode 108 report exposed a second failure surface in the
native anime player. The startup timeout and native fatal-error paths could
still call `refreshAnimePlayback` after a route had already produced frames.
That replaced an in-progress watch with a new route, which explained the
black screen and the apparently dead Retry/Change source/Back controls. A
native `PlayerView` or failed WebView could also keep Android-TV focus after
the Compose error overlay was drawn, so the remote appeared to do nothing.

### Failure surface and blast radius

- Native anime/VOD playback in `PlayerScreen`: startup timeout, fatal Media3
  error, and final stall-watchdog handoff.
- Native and WebView playback error overlays: D-pad and mouse focus ownership.
- The shared provider/resolver remains a separate upstream failure domain. A
  read-only check against the canonical Black Clover catalog id used by the
  emulator (`97940`, episode 108) currently returns HTTP 200 and two HLS
  candidates; checks against older/alternate catalog ids returned GogoAnime
  404 or Aniwave rate-limit responses. Availability is therefore
  title-id/route-dependent, and the APK cannot manufacture media when an
  upstream response is actually 404 or rate-limited.

### Fix class and plan B

- A source may fail over only before it becomes stable. After the player has
  reached READY and crossed 15 seconds of playback position, startup timeouts,
  fatal errors, and final stall recovery stay on the current source instead of
  silently replacing it mid-watch.
- Post-start errors now explain that the current source stopped and that Retry
  stays on it while Change source selects another route. Back is handled at the
  player level, and the native/WebView surface is made non-focusable while the
  opaque overlay owns D-pad/mouse input; Retry/new-mirror loading restores the
  player focus.
- MegaVid is included in the native startup-timeout classification alongside
  MegaPlay and VidNest Native. This changes only startup recovery timing; it
  does not claim the upstream route is healthy.

### Verification and release state

- In the isolated worktree, `:app:testDebugUnitTest`, `:app:lintDebug`,
  `:app:assembleDebug`, and `git diff --check` passed after the fix.
- The rebuilt debug APK was installed on the existing API-30
  `Television_1080p` emulator. Black Clover episode 108 reached a first frame
  through the primary native English route and was still rendering video at
  roughly 55 seconds; Backup edge 2 was then selected from the source picker
  and rendered through roughly 45 seconds. Both passed the earlier ~40-second
  failure boundary without an episode-108 route refresh; resolver calls after
  startup were for episode 109 prefetch.
- With emulator Wi-Fi disabled after stable playback, the forced network error
  stayed on the same source. After two local recovery attempts the precise
  error overlay remained visible; D-pad focus moved to Change source, OK
  returned to the source picker, and the hardware Back key also exited the
  failed player. Emulator Wi-Fi was re-enabled and reconnected afterward.
- Release v0.4.126 uses versionCode 140/versionName 0.4.126. Commit `ce48b5c`
  and tag `v0.4.126` were pushed to `main`. GitHub Actions run `50514753050`
  completed successfully and published the non-draft, non-prerelease
  `dt-streamz.apk`; the public latest-release API reports asset digest
  `sha256:420e0a7d02dde632fe881f96f2682c31e6bdde437edb436405535d15e3d712c4`.
- This proves source/build/emulator/release behavior only. It does not prove
  the physical VSeeBox remote, the user's Wi-Fi/DNS path, or sustained
  availability of a provider that is currently returning 404/rate-limit
  responses.

### Best next move

Install v0.4.126 on the physical VSeeBox and exercise episode 108 with the
remote in both normal and mouse modes. If the provider still returns 404 or
rate-limit responses, fix or replace that upstream resolver route separately;
the player should now keep the current source and expose a usable, precise
recovery screen instead of ejecting the viewer.

## 2026-12-22 Hianime episode-117 playback comparison

The public Black Clover episode-117 page was inspected as a bounded reference
comparison. The page itself did not serve the video: after Play it created an
embed wrapper whose nested player was
`https://anisrc.com/anilist/97940/117/sub?autoplay=1`. The embedded player used
HLS.js and its own HTML5 controls. The page exposed Default/Ryu/Warp choices for
both sub and dub, but the selected mirror was not identifiable from the public
HTML, so no claim is made about which of those mirrors was active.

During two browser samples, the active video was 1920x1080, unmuted, subtitle
enabled, `readyState=4`, and the playhead advanced continuously for roughly 30
seconds per sample. The measured buffered lead stayed roughly 35-60 seconds
ahead. This is a stable browser sample, not proof of a cold start, long watch,
or physical VSeeBox behavior. The browser automation also could not measure
seek latency because the inner controls were hidden behind an overlay.

The APK does not use that route. Its native resolver calls the first-party
VidNest contract and relays verified HLS candidates through
`view.maxxtopia.com/api/vidnest/stream`; episode 117 returned two candidates on
`megavid.buzz` and `megacloud.animanga.fun`. A read-only request through both
configured anime entries (`gogoanime` and `aniwave`) returned HTTP 200, but both
responses identified the provider as GogoAnime and returned the same candidate
pair. For this episode, those entries are therefore logical fallbacks rather
than independent playback failure domains.

### Decision and remaining gate

Do not copy the public embed or signed media URLs into the APK. Hianime's page
does not establish a stable API contract or authorization for anisrc, and a
browser sample cannot prove that route is durable on an Android-TV box. If
Diggy supplies explicit authorization and a documented integration contract,
anisrc can be evaluated as a separate, title-bound HLS candidate after the
same playlist/segment admission checks. Until then, the safe improvement path
is a same-network physical side-by-side of v0.4.126 on episode 117, followed by
an authorized route or player tuning based on measured rebuffer events.

No source code, APK, release, or live deployment was changed by this
investigation. Physical VSeeBox playback remains unverified.

## 2026-12-22 Independent player-tuning lead from the reference

The public `anisrc.com/assets/player.min.js` bundle was inspected without
copying it into the app. Its HLS.js configuration uses
`maxBufferLength=30`, `maxMaxBufferLength=40`, `backBufferLength=30`, and the
HLS worker. Its request policies allow one short retry, its fatal media path
tries `recoverMediaError()` twice, and its provider stall watchdog escalates
after about 20 seconds without playhead progress. The player also preserves a
resume position and exposes Auto/quality choices when the manifest provides
multiple levels.

The APK currently uses Media3 with a 45-second minimum and 180-second maximum
VOD buffer, a 3-second start gate, an 8-second after-rebuffer gate, a
12-second no-progress watchdog, two local recovery attempts, and a user choice
after three rebuffer transitions in 45 seconds. Those are not equivalent
policies. In particular, the APK can escalate a watchable but temporarily
slow route sooner than the reference, while its much larger maximum buffer can
consume more bandwidth and make a manual seek feel less immediate.

### Independent improvement assessment

There is a good chance of improving the APK on its own by running a bounded
Media3 A/B experiment around stall tolerance, adaptive HLS quality selection,
and seek recovery. The safest first candidate is not blindly copying the
reference buffer numbers; it is measuring whether a longer no-progress grace
period plus an explicit Auto/720p cap reduces reconnect notices without
increasing true playback failure. The current verified-source admission,
post-start no-silent-failover rule, and user "Keep watching" choice should
remain in place.

This can improve recovery and perceived smoothness, but it cannot repair a
provider CDN that sends late segments, a fixed-bitrate stream above the box's
available throughput, or a weak Wi-Fi/DNS path. A physical-box comparison is
still required before treating any tuning as fixed.

## 2026-12-22 Anisrc fallback and playback-tolerance implementation

The authorized public Anisrc player is now exposed as a clearly labeled,
title-bound fallback for every AniList anime episode. Native VidNest routes
remain first in both English Dub and Japanese / Subtitles lists; the Anisrc
entry is a selectable browser-player route rather than a copied signed media
URL. `anisrc.com` is admitted only through the existing hardened WebView
domain and redirect policy, so popup/redirect handling remains centralized.

The native VOD watchdog was also widened from 12 to 20 seconds, and its
buffer-growth grace from 8 to 12 seconds. This lets a slow but still advancing
route catch up without an immediate reconnect/source switch, while fatal HTTP
and decoder errors still surface and the existing Retry / Change source / Back
controls remain available.

### Verification and remaining gate

- `:app:compileDebugKotlin`, `:app:testDebugUnitTest`, `:app:lintDebug`,
  `:app:assembleDebug`, and `:app:assembleRelease` passed. Existing Kotlin
  deprecation and native-strip warnings remain; no new build error was found.
- The debug APK was installed on API-30 `Television_1080p`. D-pad navigation
  opened Black Clover episode 108's source picker, which showed three English
  entries with Anisrc as item 3. D-pad Down/Down/OK opened the Anisrc WebView.
- After the WebView settled, the emulator rendered Black Clover episode 108
  at `3:52` and then `4:35` of `23:51`; its accessible Back 10 seconds, Play or
  pause, Forward 10 seconds, and Seek controls were all enabled/clickable, and
  Forward advanced the playhead. No fatal/runtime/provider error appeared in
  the last 600 logcat lines.
- This is source/build/emulator evidence only. It does not prove cold-start or
  long-watch stability on every episode, physical VSeeBox remote behavior,
  provider availability over the user's Wi-Fi/DNS path, or production release.

The next gate is a same-device physical VSeeBox run of the newest Black Clover
episode with the remote, including native first choice and Anisrc fallback. Do
not publish until that route and the recovery controls pass there as well.

## 2026-12-22 v0.4.127 publication

Diggy authorized publication for testing after the source/build/emulator gate.
VersionCode 141 / versionName 0.4.127 was built from commit `29a1249` and
pushed to `main` with tag `v0.4.127`. The release workflow completed
successfully as GitHub Actions run `51190523421`, and the public GitHub Release
is non-draft/non-prerelease with the signed `dt-streamz.apk` asset. The
published asset digest is
`sha256:0bf255e8152d72155119d90ff1a1076d739caa8c1c4fe39fd9727cf569994091`.

Local release checks passed immediately before publication:
`:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`,
`:app:assembleRelease`, `git diff --check`, and the shipped-script ASCII scan.
The API-30 emulator had already rendered Black Clover episode 108 through the
Anisrc fallback with working D-pad playback controls. This remains source,
build, emulator, and public-release evidence only; physical VSeeBox playback,
real-remote behavior, and long-watch provider stability are still Diggy's
device test gate. The root `build.gradle.kts` line-ending-only change was
intentionally left unstaged and is not part of v0.4.127.

### Best next move

Install v0.4.127 on the physical VSeeBox and test the newest Black Clover
episode with the native English route, Anisrc fallback, repeated 10-second
seeks, and Retry / Change source / Back using the remote in normal and mouse
modes. Record whether any remaining skips are app-side or provider-side before
changing the playback policy again.

## 2026-12-26 Private-session catalog and movie/TV route recovery (released v0.4.128)

This patch addresses two separate failure modes reported for older movie and
TV records. First, a shared movie/TV provider incident was observed directly
through the configured native canary: HTTP 503 `provider_circuit_open` with a
cooldown, and HTTP 403 rate-limited responses in the native resolver logs.
That is the cause of the old "rate limits hit" dead end for titles such as
Bikini Royale; it is not evidence that the title is absent from the catalog.

Second, the deliberate-search-only catalog policy was expanded for the
requested older/private titles and named sequel or parody families. Those
records remain out of browse shelves, For You, and ordinary suggestions. When
the user turns on **Pause For You learning**, the Movies, TV, Anime, and global
Search surfaces show a clear private-session marker and allow a typed title
substring or close title wording to reveal the matching search-only record.
Pausing recommendations does not alter browse behavior or write new interest
history.

### Route behavior

`VidSrcProvider` no longer throws immediately when the native resolver reports
the shared provider circuit or rate-limit incident. It preserves the incident
reason in diagnostics and attempts the existing guarded browser routes through
`WebPlayer` instead. Those routes still use the app's HTTPS, host, redirect,
media-probe, and ad-block policies. The UI therefore gives the viewer a chance
to recover on a different route instead of presenting a rate-limit-only dead
end, while the final error still names what failed and how many mirrors were
tried. This is a code change and therefore a REBUILD-class recovery, not a
remote hotfix. A future remote route-health/kill-switch config could disable a
failing native route without an APK release, but it is not part of this patch.

This does not manufacture a media source. A searchable record can still have
no currently playable upstream, a provider can return "media not found," or a
browser mirror can be blocked/rate-limited. In that case the app should keep
Retry, Back, and Choose server usable and expose the precise failure instead of
claiming that the title works.

### Verification and current state

- `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, and
  `:app:assembleRelease` passed after the final private-search and fallback
  changes. `git diff --check` also passed; only the expected line-ending
  warnings for the dirty Windows worktree were emitted.
- The existing API-30 `Television_1080p` emulator was reused; no second AVD
  was created. The debug APK reports `0.4.128-debug (build 142)`.
- On the emulator, Settings showed `Pause For You learning` ON with the new
  private-search explanation. Movies showed `Private session · expanded title
  search is on`. Searching `bikini` returned Bikini Royale; searching
  `bikini jones` returned Bikini Jones and the Temple of Eros. This proves the
  visibility and private-session search path, not provider playback.
- A playback smoke for Bikini Royale reached the new guarded fallback path.
  The native route was paused by the shared incident, then the two guarded
  browser mirrors were tried. One returned media-not-found and the other
  returned a provider/content-block page, so no playable video was proven for
  that title during this run. The app's Retry, Back, and Choose server controls
  were present and accessible in the failure overlay.
- Release state: versionCode 142/versionName 0.4.128 is committed as `88afb54`,
  tagged `v0.4.128`, and pushed to `main`. GitHub Actions run `51871674678`
  completed successfully, and the public GitHub Release is non-draft and
  non-prerelease at
  `https://github.com/MaxxTopia/dt-streamz/releases/tag/v0.4.128`. Its
  published `dt-streamz.apk` asset has digest
  `sha256:2e34c1ede9ef1d6d8788f074e7448d6b9846d7e3a2a196981ed3771329fdc762`.
- The pre-existing root `build.gradle.kts` line-ending-only change remains
  untouched and unstaged; it is not part of v0.4.128.
- Physical VSeeBox playback, SuperBox remote navigation, user-network/DNS
  behavior, and long-watch stability remain unverified. Provider-side source
  availability for Tarzeena, Bikini Royale, Bikini Jones, and the additional
  private-session titles also remains an external dependency.

### Best next move

Install v0.4.128 on the physical VSeeBox and choose one affected title. Test
fresh start, Retry, Back, Choose server, and remote navigation through a short
buffer or provider failure. If playback still fails, capture the exact title,
route label, and final reason. That separates a missing or rate-limited
upstream from a box/WebView/remote defect before another release is attempted.
