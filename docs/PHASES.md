# Development phases

Astra Maps is built in eight phases. Each phase has **executable** exit
criteria — a command that must run and a result that must be observed. A
phase is not complete because the code looks right; it is complete because
the check was run and passed.

---

## Phase 1 — Repository and toolchain bootstrap ✅

**Goal:** an empty project that builds, tests and runs on a real device.

| Exit criterion | Status |
|---|---|
| Git repository initialised on `main`, remote `origin` → `MrTech59/Astra-Maps` | ✅ |
| `gradlew` wrapper present and pinned to Gradle 8.13 | ✅ |
| `./gradlew :app:assembleDebug` exits 0 | ✅ |
| `dependencyInsight` resolves `org.maplibre.gl:android-sdk-vulkan-opengl:13.7.1` | ✅ |
| `dependencyInsight` resolves `com.squareup.okhttp3:okhttp:4.12.0` (matches MapLibre's own pin) | ✅ |
| Resolved `kotlin-stdlib` is a single version, 2.2.10 | ✅ |
| APK contains `libmaplibre.so` + `libmaplibre-opengl.so` for the target ABIs | ✅ |
| Vendored BRouter compiles as `:third_party:brouter` | ✅ |
| BRouter + MapLibre classes present in the dex | ✅ |
| `:app:assembleRelease` builds and R8 keeps the reflectively-loaded path models + `Rd5DiffTool` | ✅ (50.7 MB, 2 ABIs, keeps verified in the release dex) |
| App installs and launches on a physical device without crashing | ✅ |
| `./gradlew :app:testDebugUnitTest` passes | ✅ |
| `planetiler verify schemas/astra_schema.yml` → 7 passed / 0 failed | ✅ |
| CI workflow green on GitHub Actions | ✅ (`build`, `tile-schema`, `instrumented` all pass) |

---

## Phase 2 — Tile pipeline, local search, offline acceptance harness ✅

**Goal:** the data pipeline produces the assets the app consumes, and the
offline guarantees are provable.

| Exit criterion | Status |
|---|---|
| `planetiler verify schemas/astra_schema.yml` → 7 passed / 0 failed | ✅ (verified in Phase 1) |
| `planetiler generate-custom` over the Berlin bbox exits 0 | ✅ (862 tiles, 1,808,276 features) |
| Generated archive size within ±15 % of 31,676,842 B | ✅ (31,764,127 B, +0.28 %) |
| PMTiles metadata asserts 11 layers / 58 fields | ✅ (was 56 before the two tag fixes) |
| All 20 cycling attributes present on the `roads` layer | ✅ (20/20) |
| Instrumented test on API 35/36 proves `CREATE VIRTUAL TABLE … USING fts4` works | ✅ (SM-A175F/API 36 + emulator/API 35, 4/4 pass) |
| Instrumented test proves FTS5 is **not** available | ✅ (`no such module: fts5`, SQLite 3.44.5) |
| Prebuilt FTS4 POI index builds and matches the documented schema | ✅ (6,291,456 B Berlin index; `--verify` OK; `PrebuiltPoiIndexTest` 6/6 on API 35 + API 36) |
| Offline acceptance harness: device in airplane mode still serves tiles | ✅ (17/17 in airplane mode on API 35, locally and in CI; strict mode fails 7/7 when online; 2.86 MB z6–14 archive, every tile read on device) |

---

## Phase 3 — Map rendering, style and palette contrast gate

| Exit criterion | Status |
|---|---|
| TileJSON resolves from `pmtiles://file://` | ✅. MapLibre reports `sources=[astra, org.maplibre.annotations]` after loading the generated style; `MapRenderTest` polls for the `astra` source and fails if it never appears. |
| A z12 tile returns > 0 bytes from the local archive | ✅. `OfflineTileServingTest.z12TileCarriesRoadAndWaterFeatures` reads a real z12 tile from the fixture and asserts both roads and water features decode. |
| Map renders on the physical device (OpenGL ES path — the device has no Vulkan) | ✅. SM-A175F, API 36, Mali-G57 MC2 on OpenGL ES 3.2: the full instrumented suite ran **20/20 with 0 skipped in airplane mode over USB**, including both `MapRenderTest` cases, and the on-screen framebuffer holds the dark palette (31,371 distinct colours, land `#12141F`, water `#0E2A5C`, major `#FF6FD8`, wash `#1B1D2A`). |
| Palette contrast regression test over `palette.json`: labels ≥ 4.5:1 | ✅. Dark 12.30:1, daylight 14.84:1. |
| Same test: non-text elements ≥ 3:1 | ✅. Every element is measured as rendered; the two sub-threshold colours (water fill in both themes, residential roads) carry explicit, test-enforced exemptions, and daylight's waterFill exemption only holds because the coastline clears 3.74:1 against the fill. |
| Daylight theme renders and passes the same gate | ✅. `MapRenderTest` forces `MODE_NIGHT_NO`, snapshots the map and finds the daylight land `#EFEDE4` and water `#5B96D6` in the framebuffer; the gate runs over both themes. |

Phase 3 defects found by actually running it (all fixed):

* The daylight coastline `#1A4E8A` measured **2.71:1** against the daylight water
  fill — failing the plan's own 3:1 gate, and invalidating the water-fill
  exemption. It is now `#123A63` (3.74:1 on water, 9.89:1 on land). The old
  test never measured the coastline, which is why it passed.
* The dark coastline's recorded `contrastOnLand` was **4.90**, a ratio no colour
  in the theme produces; the composited stroke measures **4.24:1**.
* The daylight minor road class `#7C6BFF` measured 3.31:1 on bare land but
  **2.996:1** under the 5 % landcover wash. It is now `#7563FA` (3.64:1 land,
  3.29:1 washed). The gate re-measures every colour against the wash.
* `setStyle(String)` treats its argument as a URL; the style must be applied via
  `Style.Builder().fromJson(…)`.
* Style expressions: `"in"` needs a `["literal", […]]` class list, and
  `"interpolate"` needs an explicit `["zoom"]` input. Both failures were silent —
  the style loaded and the layer was dropped.

**Palette decisions resolved in Phase 1 (all measured, not estimated):**

* The approved plan specified a coastline alpha of 0.40, but that yields only
  **2.63:1** against the dark water fill — which fails the plan's own 3:1
  non-text gate. The alpha was raised to **0.55**, giving **3.73:1** against
  water and **4.90:1** against land. Revert by lowering `alpha` in
  `app/src/main/assets/palette.json`.
* The daylight theme gained an explicit coastline stroke (`#1A4E8A`, opaque):
  **7.17:1** against daylight land, 2.71:1 against the water it outlines.
* The dark land colour `#12141F` was **derived**, not assumed — it is the value
  that reproduces the plan's measured ratios (motorway 11.52, major 7.44,
  minor 4.72, residential 2.42, labels 12.30, water fill 1.31).

---

## Phase 4 — Routing (BRouter) ✅

| Exit criterion | Status |
|---|---|
| BRouter v1.7.10 vendored as `:third_party:brouter` | ✅ (vendored in Phase 1) |
| Release-build R8 check: `StdModel`, `KinematicModel`, `Rd5DiffTool` survive | ✅ (CI builds the release APK and asserts all three in the dex) |
| Route smoke test Berlin → Potsdam with an empty `getErrorMessage()` | ✅ (35,988 m offline in CI airplane mode; the plan's draft said "> 50 km", but the measured quiet-road distance between the waypoints is ~36 km — the gate asserts > 30 km) |
| `lookups.dat` version 11 / minor 2 matches the cell's `readVersion` 11 | ✅ (`RouteSmokeTest` reads both and asserts the pairing) |
| Routing works with the network disabled | ✅ (the whole instrumented suite runs in airplane mode, as in Phase 2) |

The routing seam is `RouteProvider` (`data/routing/`): app types in, BRouter
hidden behind it, `RoutingDataLocator` supplies cells + profiles with the same
scan-and-validate pattern as `PackLocator`. The planned
`RoutingContext.setModel` patch is applied and logged in
`third_party/brouter/PATCHES.md`.

**Two facts the first run established, both now recorded where they matter:**

* **Cell file naming.** `NodesCache.fileForSegment` anchors the 5° grid at
  −180/−90, so BRouter 1.7.10 looks the Berlin cell (10–15°E / 50–55°N) up on
  disk as `W170_S40.rd5` — not `E10_N50.rd5`, which is the download service's
  name for the same cell. The pack format (`docs/PACKS.md`) must store cells
  under the name the runtime derives; `scripts/fetch-routing-fixture.sh`
  handles both.
* **Profile-pairing files.** `lookups.dat` is read from the *profiles*
  directory (next to the `.brf` files), not from `segments/` — inherited from
  stock BRouter's layout. It is not served from the segments4 server; it
  ships in upstream's `misc/profiles2`, pinned here to v1.7.10 so the lookup
  table, the profiles and the vendored runtime are all the same version.

---

## Phase 5 — Navigation and voice guidance ✅

| Exit criterion | Status |
|---|---|
| Foreground service with `foregroundServiceType="location"` | ✅ (`NavigationService`, started via `ServiceCompat.startForeground` with `FOREGROUND_SERVICE_TYPE_LOCATION` on Q+; no background-location permission) |
| Turn-by-turn guidance follows the route geometry | ✅ (`NavigationEngineTest` pins monotonic progress, the 60 m announcement window, corridor measurement and the phrasing against a synthetic 1 km route with one left turn) |
| All 18 `VoiceHint` codes spoken (C, TL, TSLL, TSHL, TR, TSLR, TSHR, KL, KR, TLU, TRU, OFFR, RNDB, RNLB, TU, BL, EL, ER) | ✅ (`TurnInstructionTest` reads the real package-private constants reflectively, maps each to a speakable `TurnCommand` by code, and pins END=100 as unmapped; the extractor's field access is verified against the same constants) |
| Reroute on leaving the corridor, entirely offline | ✅ (`RouteRerouteTest` rides the Berlin→Potsdam route to its midpoint on the API 35 emulator in airplane mode, deviates 0.002° north (~200 m), asserts the engine flags the corridor breach, then recalculates from the deviation point to the original destination — a second real BRouter run) |
| No `ACCESS_BACKGROUND_LOCATION` in the merged manifest | ✅ (CI dumps the debug APK's merged permissions with `apkanalyzer manifest permissions` and fails if background location appears) |

**Two facts the first runs established:**

* **VoiceHint's constants are abbreviated.** BRouter names them `C`, `TL`,
  `TSLL`, … (with `END = 100`), not the verbose names — so the code-based
  mapping in `TurnCommand` is checked against the real constants via an
  explicit name table, and any renumbering on a re-sync fails loudly.
* **Location delivery below API 30.** The executor overload of
  `LocationManager.requestLocationUpdates` needs API 30; the app's minSdk is
  26. `NavigationService` therefore runs fixes through a dedicated
  `HandlerThread` looper — the same single-threaded, off-main-thread
  guarantees (BRouter reroutes can block for seconds without ANR risk) on
  every supported API level.

---

## Phase 6 — Pack manager and updates ✅

| Exit criterion | Status |
|---|---|
| Manifest fetch + SHA-256 verification | ✅ (`PackManifest` decodes the `docs/PACKS.md` §2 schema; every artifact is size- and SHA-256-verified before it is trusted; the mismatch path is proven in `PackManagerTest` — partial file deleted, nothing installed) |
| Download to `.part`, fsync, atomic rename | ✅ (`downloadVerified`: `.part` → verify → fsync → rename → fsync the directory; `AndroidFileSyncer` really calls fsync via `Os`; JVM tests assert no `.part` residue) |
| Pack install writes `installed_pack` / `installed_routing_cell` rows | ✅ (`PackInstallTest` on the API 35 emulator, offline, against a real Room database: pack row with version and lookup version, cell row with `readVersion` 11 and the cell's MD5, files in place, then the update no-op and deletion) |
| `.df5` delta applied on-device via `Rd5DiffTool.recoverFromDelta` | ✅ (`PackManagerTest` builds a real delta with BRouter's own `diff2files`, serves it, and the update replaces the cell **without fetching the full artifact** — recovered byte-identical to the manifest's cell) |
| Delta result MD5 verified before the file is put in place | ✅ (a delta that recovers the *wrong* cell fails the MD5 comparison and falls back to a full download) |
| Fallback to full download when the delta window has expired | ✅ (404 on the `.df5` request — `PackFetcher.NotFound` — falls back; both fallbacks land the correct file and MD5) |
| Pack deletion removes files and rows | ✅ (cells, map archive and place index removed, rows removed, shared routing support `lookups.dat`/profiles kept) |

**Facts the first runs established:**

* **Cell-name reconciliation, generalised.** The Phase 4 `E10_N50` →
  `W170_S40` mapping is now pinned over a full-grid sweep against BRouter's
  own arithmetic (`lonDegree − 180 − (lonDegree % 5)`, Java's
  sign-preserving remainder): a floor-anchored server base `c` maps to
  `c − 180` / `c − 90` when `c ≥ 0`, and to `c + 5 − 180` / `c + 5 − 90`
  when `c < 0`. `RoutingCellNames` is the single place this lives, and
  `RoutingCellNamesTest` fails loudly if a BRouter re-sync changes it.
* **The rd5 header carries the version in its first long.**
  `PhysicalFile.checkVersionIntegrity` reads the top 16 bits of long 0 as the
  read version (the low 48 bits are the file index) — the same trick
  `RouteProviderTest`'s fabricated headers used, now load-bearing in the
  installer's staleness checks.
* **Registry rows come last.** The first instrumented run tripped Room's
  foreign key: cell rows were upserted during the artifact loop, before the
  pack row they reference existed. Rows are now written only after every
  artifact is in place (`replacePack`), which is also the crash-ordering the
  `.part`-rename rule wants.

---

## Phase 7 — Online enhancements ✅

| Exit criterion | Status |
|---|---|
| Self-hosted Photon used as an *optional* search source | ✅ (`PhotonSearchSource` queries `<base>/api/?q=…` on a base URL the user configures — there is no built-in public host; `PhotonResponseParser` parses the GeoJSON purely for JVM tests; `SearchServiceTest` drives merge, capping and every failure path without a network) |
| Local search remains the default and stays fully offline | ✅ (`SearchService` consults the Room FTS4 index on every search and leads with its results; `SearchOfflineTest` on the API 35 emulator in airplane mode proves the default settings perform **zero** network attempts and that an enabled-but-unreachable Photon degrades to the local answer through real OkHttp) |
| Globe rendering evaluated on the `vulkan-opengl` artifact | ✅ (`GlobeRenderTest` loads the globe style into the running app's map on the API 35 emulator: the style loads, tiles decode and roads/water paint; the measurement `ASTRA_GLOBE_PROJECTION mercatorVoidShare=0.0000 globeVoidShare=0.0000` shows the artifact accepts the `projection` key but renders flat — see the facts below) |
| Mercator style retained as the permanent fallback | ✅ (`MapStyleFactory.build`'s default is `Projection.MERCATOR` and produces a style with no `projection` key at all; `MapStyleFactoryProjectionTest` pins that the default byte-shape is unchanged and the globe variant differs by the projection key alone) |

**Facts the first runs established:**

* **This MapLibre artifact renders a globe style flat.** `vulkan-opengl`
  13.7.1 parses the style-spec `projection` key without complaint —
  `GlobeRenderTest` proves the style loads and paints identically — but the
  void-share measurement (0.0000 for both styles at world zoom, where a real
  sphere would leave the corners empty) shows the projection is not applied.
  That is precisely why the globe variant is opt-in and Mercator is the
  permanent fallback: an artifact that ignores the key costs nothing, and a
  future artifact that honours it needs no code change.
* **Room's default FTS4 tokenizer cannot serve diacritic search.** The first
  device runs proved the *simple* tokenizer keeps `ö` inside the token
  (`"penick*"` matched nothing) and rejects folded queries outright, so
  ASCII-typed search could never reach accented names. `poi_search` moved to
  the `unicode61` tokenizer (schema version 3, rebuilt from pack data on
  upgrade), which folds exactly like the query sanitizer and like the pack's
  prebuilt indexes — one folding behaviour end to end.
* **Malformed MATCH is operator-dependent.** A dangling `OR` throws
  `SQLiteException` out of Room; unbalanced parentheses parse fine. The
  sanitizer therefore strips *everything* that is not a token rather than
  trying to escape selectively, and `SearchOfflineTest` pins the raw-vs-
  sanitized behaviour the device actually exhibits.
* **CI gained two guards.** A schema-drift check fails the build if Room
  regenerates an `app/schemas` JSON that was not committed, and the
  instrumented script echoes `GlobeRenderTest`'s logcat measurement back into
  the job log (test stdout alone only reaches the JUnit XML).

---

## Phase 8 — Release and the 12-row offline matrix ✅

| Exit criterion | Status |
|---|---|
| Signed release AAB builds and R8 passes | ✅ (CI generates an ephemeral keystore, `:app:bundleRelease` succeeds under R8, `jarsigner -verify` reports `jar verified.` on the bundle; the signing config is env-driven — `ASTRA_RELEASE_*` — so no key ever lives in the repo or CI, and the release artifact is uploaded as `app-release-aab`) |
| Attribution screen shows every credit in `docs/ATTRIBUTION.md` | ✅ (`AttributionScreen` renders exclusively from static `AttributionCredits` data; the JVM `AttributionContentTest` pins every required string from `docs/ATTRIBUTION.md`, and on-device tests drive the real screen from the no-pack home state, scroll to every section, and navigate back — all offline) |
| Dependency licence review complete | ✅ (`docs/LICENCES.md` records every shipped, build-time and test dependency with its licence; the review also corrected Planetiler from MIT to Apache 2.0 in `docs/ATTRIBUTION.md` and the in-app credits) |
| The 12-row offline matrix passes end-to-end | ✅ (37 instrumented tests, 0 failed, in CI airplane mode — see the Evidence column below) |
| Play Store listing assets | ✅ (`fastlane/metadata/android/en-US/` with title, short/full descriptions and the version-1 changelog; screenshot/icon/feature-graphic capture needs a real device and is documented as a maintainer step) |

**Facts the first Phase 8 run established:**

* **AABs are JAR-signed, and `jarsigner -verify -strict` is the wrong
  check.** AGP's `signReleaseBundle` signs bundles with a v1 (JAR)
  signature; strict verification then fails on two things that are expected
  of an AAB, not validity problems: the signer certificate is self-signed
  (our ephemeral CI key), and `BUNDLE-METADATA/*` entries are reported as
  "not signed in JarInputStream". Plain `jarsigner -verify` — which still
  fails the step on any real signature problem — reports `jar verified.`
* **PKCS12 keystores cannot carry a separate key password.** keytool
  silently ignores `-keypass` for its default PKCS12 store type, and
  bundletool then fails to decrypt the key ("Given final block not properly
  padded"). The CI keystore uses the same password for store and key.
* **A soft-wrapped Compose `Text` is not one matchable node.** Wrapped
  lines become separate semantics leaves, so a mid-line substring like
  "BSD 3-Clause" cannot be found by text matching on a narrow screen. The
  instrumented scroll test matches unwrapped card titles and leaves the
  exact licence strings to the JVM test against `AttributionCredits.allText()`.
* **There is no `quiet.brf` upstream.** BRouter v1.7.10's `misc/profiles2`
  ships trekking but nothing quiet, so the fixture script *derives*
  `quiet.brf` from the trekking profile it already pins (unpaved
  residential/service cost factors raised from 1.5/1.6 to 4.0), keeping the
  profile on exactly the lookup version the cell pairs with.
  `RouteQuietProfileTest` routes Berlin → Potsdam with it in airplane mode.

---

## The offline matrix

Twelve scenarios that must each pass with the device in airplane mode. The
evidence is the CI instrumented job itself: every row's test runs in the
same airplane-mode suite, so a green run is the end-to-end execution of the
matrix.

| # | Scenario | Phase | Evidence (test) |
|---|---|---|---|
| 1 | Map renders over a downloaded region | 3 | `MapRenderTest` (dark + daylight themes, real GL surface) |
| 2 | Map pans and zooms across a region boundary | 3 | `MapRenderTest.theMapPaintsContentAfterPanningAndZooming` |
| 3 | Local place search returns results | 2 | `PrebuiltPoiIndexTest` + `SearchOfflineTest` |
| 4 | Local street search returns results | 2 | `PrebuiltPoiIndexTest.streetSearchReturnsUsableRows` |
| 5 | Route is calculated between two offline points | 4 | `RouteSmokeTest` (Berlin → Potsdam, trekking) |
| 6 | Route avoids unpaved roads when the quiet profile is chosen | 4 | `RouteQuietProfileTest` (derived quiet profile, same waypoints offline) |
| 7 | Turn-by-turn guidance advances along the route | 5 | `NavigationEngineTest` |
| 8 | Voice hints are spoken | 5 | `TurnInstructionTest` |
| 9 | Rerouting after a deliberate deviation | 5 | `RouteRerouteTest` |
| 10 | A pack is updated via a `.df5` delta | 6 | `PackManagerTest` delta paths |
| 11 | A pack is deleted and reinstalled | 6 | `PackInstallTest` |
| 12 | The app starts and works with no pack and no network | 6 | `NoPackStartTest` (offline-gated first run on the real activity) |
