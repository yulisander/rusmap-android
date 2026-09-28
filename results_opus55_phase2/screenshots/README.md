# Снимки эмулятора (фаза 2)

Android 16 ATD API 36 x86_64, экран 1080×2400 (снимки уменьшены до 720×1600), `-gpu swangle_indirect`. Кадры 01–20 — итоговая debug-сборка проверки с нуля; 21–29 — release: прошлая 0.1.0 и новая 0.2.0, установленная поверх неё; 30–32 — экран настроек release без ключа.

| Файл | Что видно |
|---|---|
| `01-borders-day-z3-asia.jpg` | День, z3: Россия, Монголия, Китай, Южная Азия — государственные границы сиреневые с белым ореолом, регионы — бледный пунктир, спорные — пунктир |
| `02-borders-day-z4-korea.jpg` | День, z4: Корейский полуостров — граница КНДР/Китай/Россия, демаркационная линия; морские границы — точки |
| `03-borders-day-z6-korea.jpg` | День, z6 |
| `04-borders-day-z9-dmz.jpg` | День, z9: линия разграничения у Пханмунджома, дороги поверх границы |
| `05-borders-day-z12-dmz.jpg` | День, z12: крупно, граница с ореолом под дорогами и подписями |
| `06-borders-day-z9-regions-seoul.jpg` | День, z9: границы регионов (Сеул/Кёнгидо) — слабее государственных |
| `07-borders-day-z14-narva-ivangorod.jpg` | День, z14: Нарва (Эстония) — Ивангород (Россия), граница по реке |
| `08-borders-night-z4-korea.jpg` | Ночь, z4: розовая линия с тёмным ореолом |
| `09-borders-night-z9-dmz.jpg` | Ночь, z9 |
| `10-borders-night-z14-narva-ivangorod.jpg` | Ночь, z14: Нарва — Ивангород |
| `11-osm-signals-day-z15-seoul-station.jpg` | Обычная карта без маршрута, GPS и ключа, z15: светофоры OSM у Сеульского вокзала (светофоры перекрёстка — один значок) |
| `12-osm-signals-day-z16-seoul-station.jpg` | То же, z16 |
| `13-osm-signals-day-z17-seoul-station.jpg` | То же, z17: значки над дорогами и мостами, подписи поверх |
| `14-osm-signals-day-z16-moscow-lubyanka.jpg` | Москва, Лубянка, z16 |
| `15-osm-signals-day-z17-moscow-lubyanka.jpg` | Москва, Лубянка, z17 |
| `16-osm-signals-night-z17-seoul-station.jpg` | Ночь, z17: светофоры OSM у Сеульского вокзала |
| `17-osm-signals-night-z17-moscow-lubyanka.jpg` | Ночь, z17: Лубянка |
| `18-live-debug-fake-day-1.jpg` | ТОЛЬКО DEBUG-сборка, вымышленный источник (плашка «тестовые данные»): просмотр карты без маршрута — по кружку на каждый подход, у своего рукава |
| `19-live-debug-fake-day-2.jpg` | То же через 4 с: секунды убывают |
| `20-live-debug-fake-night.jpg` | То же ночью |
| `21-release-before-day-border-z4.jpg` | ДО: установленный release 0.1.0 (versionCode 1), z4 — серые границы |
| `22-release-before-day-border-z9.jpg` | ДО: 0.1.0, z9 |
| `23-release-before-night-border-z4.jpg` | ДО: 0.1.0 ночью, z4 — границы почти не видны |
| `24-release-before-seoul-station-z17.jpg` | ДО: 0.1.0, z17 у Сеульского вокзала — светофоров нет |
| `25-release-after-update-launch.jpg` | ПОСЛЕ: 0.2.0 установлен поверх (adb install -r, тот же сертификат), данные сохранены, светофоры OSM без ключа и без секунд |
| `26-release-after-moscow-z17.jpg` | ПОСЛЕ: release 0.2.0, Лубянка z17 |
| `27-release-after-day-border-z4.jpg` | ПОСЛЕ: release 0.2.0, z4 |
| `28-release-after-day-border-z9.jpg` | ПОСЛЕ: release 0.2.0, z9 |
| `29-release-after-night-border-z4.jpg` | ПОСЛЕ: release 0.2.0 ночью, z4 |
| `30-release-settings-signals-1.jpg` | Release без ключа: «Ещё → Светофоры» — секунды требуют ключ T-DATA (Сеул), светофоры OSM — без ключа; легенда |
| `31-release-settings-signals-2.jpg` | Release: источники данных (OpenStreetMap/Overpass и T-DATA), лимиты, ключ не задан |
| `32-release-settings-signals-night.jpg` | Release: тот же экран ночью |
