# RusMap phase 3 — user cannot see traffic lights in installed 0.2.0

## User report
On the real phone, release 0.2.0 shows no visible traffic lights. Treat this as a product failure even though emulator screenshots contained small static icons.

## Verified UX causes in 0.2.0
- static OSM positions only appear at z15+;
- icons are small neutral grey housings and easy to miss;
- loading/error/empty/zoom-needed state is hidden in Settings instead of visible on the map;
- public Overpass may be slow/unavailable;
- old persisted switch state may be off;
- OSM coverage may be empty in the user's viewport.

## Required correction
1. Inspect the complete implementation and reproduce release behaviour, including update from 0.2.0 with persisted settings.
2. Add a compact, non-obstructive map status for the traffic-light layer with honest states: disabled, zoom in, loading, count loaded/cached, no mapped signals, network error + retry. No silent absence.
3. Make static traffic-light locations clearly recognizable and high-contrast in day/night without implying a current red/yellow/green phase. Enlarge/rework marker if necessary. Preserve labels and roads.
4. Make useful positions appear at a normal close-map scale, preferably z14 with clustering if network/tile limits permit. Justify and test thresholds and large-phone/tablet viewports. Avoid abusive Overpass queries.
5. Provide an obvious quick path to enable the layer from the map when disabled. Respect an explicit user opt-out; do not secretly reset it.
6. Improve Overpass resilience and observable diagnostics. Validate configured endpoints and failover; do not invent data. Keep debounce, cancellation, rate limiting, disk cache, offline fallback and ODbL attribution.
7. Investigate whether safe additional OSM tagging (`crossing=traffic_signals`) is needed. Do not mix pedestrian-only and vehicle-light semantics without explicit visual/UX distinction.
8. Tapping a static marker should identify it as an OSM-mapped traffic-light location and state that live colour/seconds are unavailable. Real countdowns still require fresh T-DATA; never fake them.
9. Add regression tests for all visibility/status/error/empty/off/cache states, migration/update behaviour, z14/z15 boundaries, clustering and day/night contrast.
10. Test release on Android emulator with real network at multiple places: Seoul Station/City Hall, at least one other Korean city, and Moscow. Record screenshots showing status and markers. Verify no crash/ANR and no debug fixtures in release.
11. Build signed arm64 release version 0.2.1/versionCode 3 using the same certificate so it updates over 0.2.0. Do not deliver until all gates pass.

## Coordination
Polyglot Nav currently has the shared emulator. Implement and run non-device gates now; wait for that emulator to be released before RusMap device QA. Do not kill another project's emulator.

## Completion
Commit changes, create `results_opus55_phase3/COMPLETE.json`, report exact tests, screenshots, APK hash/signature and limitations. Do not call the task complete merely because markers appear in a specially chosen debug screenshot.