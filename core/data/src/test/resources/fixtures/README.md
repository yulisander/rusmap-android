# Test fixtures

Recorded once on 2026-09-25 with an identifying User-Agent, respecting provider policies (single requests,
≥2 s apart). Tests never contact public services; they replay these files through MockWebServer.

| File | Source | Notes |
|---|---|---|
| `nominatim_search_seoul_station.json` | nominatim.openstreetmap.org `/search?q=서울역` | trimmed to 2 results |
| `nominatim_category_pharmacy.json` | `/search?q=[amenity=pharmacy] 37.56630,126.97790&viewbox=…&bounded=1` (search near a point, re-recorded 2026-09-28) | trimmed to the 3 nearest results |
| `openfreemap_liberty.json`, `openfreemap_dark.json` | tiles.openfreemap.org `/styles/liberty`, `/styles/dark` (2026-09-28) | unmodified; used to test the RusMap palette on the real styles |
| `nominatim_reverse.json` | `/reverse?lat=37.5663&lon=126.9779` | unmodified |
| `osrm_car_route.json` | routing.openstreetmap.de `routed-car` | unmodified |
| `osrm_car_alternatives_synthetic.json` | derived from `osrm_car_route.json` | **synthetic**: second route is a copy with edited distance/duration |
| `osrm_noroute.json`, `osrm_exclude_unsupported.json` | FOSSGIS OSRM error bodies (HTTP 400) | unmodified |
| `photon_seoul_synthetic.json` | written by hand in the documented Photon GeoJSON format | **synthetic**: no public Photon instance was queried; the last three features are deliberately malformed |

Data © OpenStreetMap contributors, ODbL 1.0 (https://www.openstreetmap.org/copyright).
