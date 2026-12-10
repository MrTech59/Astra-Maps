# Dependency licences

A review of everything the release build ships, so the Play listing's
"data safety" answers and the in-app attribution screen rest on a checked
table rather than memory. `docs/ATTRIBUTION.md` remains the user-facing
canonical surface; this document is the maintainer-facing record.

## Shipped in the APK / AAB

| Dependency | Version | Licence | Source |
|---|---|---|---|
| MapLibre Native for Android (`org.maplibre.gl:android-sdk-vulkan-opengl`) | 13.7.1 | BSD 2-Clause | [maplibre-native](https://github.com/maplibre/maplibre-native) |
| BRouter (vendored `:third_party:brouter`) | 1.7.10 | MIT | [abrensch/brouter](https://github.com/abrensch/brouter), `third_party/brouter/LICENSE` |
| OkHttp (`com.squareup.okhttp3:okhttp`) | 4.12.0 | Apache 2.0 | [square/okhttp](https://github.com/square/okhttp) |
| kotlinx.serialization (`org.jetbrains.kotlinx:kotlinx-serialization-json`) | 1.9.0 | Apache 2.0 | [Kotlin/kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) |
| kotlinx-coroutines-android | 1.10.2 | Apache 2.0 | [Kotlin/kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) |
| Kotlin standard library | 2.2.10 | Apache 2.0 | [JetBrains/kotlin](https://github.com/JetBrains/kotlin) |
| androidx.core:core-ktx | 1.16.0 | Apache 2.0 | [androidx](https://androidx.dev/) |
| androidx.activity:activity-compose | 1.10.1 | Apache 2.0 | androidx |
| androidx.lifecycle (runtime-compose, viewmodel-compose) | 2.9.4 | Apache 2.0 | androidx |
| androidx.compose (BOM 2025.06.01: ui, ui-graphics, material3) | BOM-managed | Apache 2.0 | androidx |
| androidx.room (runtime, ktx) | 2.8.5 | Apache 2.0 | androidx |
| AndroidX Room compiler (KSP, build-time only) | 2.8.5 | Apache 2.0 | androidx |

## Build-time and test-only (never shipped)

| Dependency | Version | Licence | Where |
|---|---|---|---|
| Android Gradle Plugin | 8.12.0 | Apache 2.0 | build |
| Kotlin Gradle plugin / KSP | 2.2.10 | Apache 2.0 | build |
| Planetiler (tile build tool, `tools/`) | 0.10.2 | Apache 2.0 | host only |
| junit | 4.13.2 | EPL 1.0 | unit tests |
| Robolectric | 4.14.1 | MIT | unit tests |
| androidx.test (core, ext:junit, runner) | 1.7.0 | Apache 2.0 | instrumented tests |
| Espresso core | 3.7.0 | Apache 2.0 | instrumented tests |
| Compose UI test (BOM-managed) | BOM-managed | Apache 2.0 | instrumented tests |
| kotlinx-coroutines-test | 1.10.2 | Apache 2.0 | unit tests |

## Assets

| Asset | Licence |
|---|---|
| Noto Sans (bundled map style font) | SIL Open Font License 1.1 |
| Maki icons (map style icons) | CC0 1.0 |
| `berlin_mitte.pmtiles`, `astra_poi_fixture.db` (test fixtures) | ODbL 1.0, OSM derivative database |

## Compliance notes

* **Apache 2.0** (AndroidX, OkHttp, kotlinx, Kotlin): attribution in the
  in-app About screen satisfies the NOTICE requirement; no NOTICE file
  content is reproduced verbatim by these libraries.
* **BSD 2-Clause** (MapLibre): its copyright notice and permission notice
  are reproduced in the About screen ("MapLibre Native for Android — BSD
  2-Clause"). MapLibre's distribution additionally asks that MapLibre be
  credited on the map surface; the OSM attribution line and the credit block
  cover this.
* **MIT** (BRouter, vendored): the upstream `LICENSE` file ships inside
  `third_party/brouter/`, and the About screen names BRouter under MIT.
* **SIL OFL 1.1** (Noto Sans): font name credited; the licence text need
  not ship with the style, but the Reserved Font Name notice must not be
  removed from the font files themselves.
* **CC0 / CC BY** (Maki, styling conventions): CC0 needs nothing; CC BY
  attribution is in the About screen with the "adapted from" wording the
  attribution document requires.
* **ODbL 1.0** (OpenStreetMap data): the contractual disclosure —
  "© OpenStreetMap contributors, ODbL 1.0" with a link to the copyright
  page — is rendered on the map surface and in the About screen, offline.

## Play policy statement

Astra Maps requests no dangerous permissions beyond what the manifest
declares (CI fails the build if `ACCESS_BACKGROUND_LOCATION` ever appears),
performs no analytics or tracking, and ships no third-party ad or crash
SDKs. All outbound network traffic is: pack/delta downloads from
GitHub Releases, optional self-hosted Photon queries, and nothing else —
disclosed in the About screen's "Remote services" section. The Play
listing's data-safety form can therefore answer "no data collected, no
data shared" for first-party purposes, with the network uses above
declared as required functionality.
