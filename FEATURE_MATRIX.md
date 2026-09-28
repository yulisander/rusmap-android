# FEATURE_MATRIX — возможности KakaoMap и их статус в RusMap

RusMap **не является KakaoMap** и не заявляет паритета. Закрытые данные Kakao (POI-база с отзывами, живой транспорт
Кореи, пробки, Roadview, планы помещений) недоступны без лицензированных источников. Таблица честно показывает,
что реально работает на открытых данных.

Статусы: **implemented** — работает на открытых данных; **partial** — работает с оговорками;
**provider-required** — есть интерфейс и UI «Требуется поставщик данных», в демо-режиме — вымышленные данные с
меткой «ДЕМО»; **out-of-scope** — не реализуется в этом проекте.

Пути: `D` = `core/domain/src/main/kotlin/com/alex/rusmap/core/domain`, `DT` = `core/data/src/main/kotlin/com/alex/rusmap/core/data`,
`A` = `app/src/main/java/com/alex/rusmap`, тесты — `*/src/test/…`.

## Карта

| Возможность KakaoMap | Статус | Доказательство / ограничения |
|---|---|---|
| Векторная карта, панорамирование, масштаб, поворот, наклон | implemented | MapLibre Native 13.6.1 (`A/ui/map/MapLibreHost.kt`), стили OpenFreeMap; запускается на устройстве, в JVM-тестах не отрисовывается |
| Кнопки масштаба, сброс на север, компас | implemented | `A/ui/map/MapControls.kt` (`MapControlColumn`), команды камеры `CameraAction` |
| Масштабная линейка | implemented | `ScaleBar` + `ScaleBarMath` |
| Координаты центра / точки, копирование | implemented | `CoordinateFormatter` (десятичные и Г/М/С), тест `FormatTest` |
| 3D-вид и объёмные здания | implemented | наклон 60°, `fill-extrusion` по `render_height` (OpenMapTiles) — свой слой, если в стиле нет (`MapOverlays.install`) |
| Спутниковый снимок (Skyview) | provider-required | нет бесплатного снимка с подходящими условиями; в UI не показывается кнопка-обманка |
| Несколько стилей, тёмная тема | implemented | 5 стилей OpenFreeMap + «RusMap: контрастная» (по умолчанию, день/ночь по теме), тема системы/светлая/тёмная; тест `MapViewModelTest` (смена URL стиля) |
| Выразительная карта: цвет по классу дорог, здания с контуром | implemented | `DT/style/StylePainter.kt`, `MapPalette.kt`: перекраска слоёв стиля OpenFreeMap через style spec (по `source-layer` и классам из фильтров, `match` по `class` внутри общих слоёв), здания с fill+outline на всех масштабах, вода/зелень/фон/подписи; ночная палитра; тесты `StylePainterTest` на реальных стилях liberty/dark (ΔE, контраст WCAG), снимки до/после — `results_opus55/screenshots` |
| Русские подписи с корейскими оригиналами | implemented | `DT/style/StyleLocalizer.kt` (`name:ru` + `name`), тест `StyleAndOverpassTest` |
| Атрибуция и лицензии | implemented | постоянная подпись на карте, экран «О приложении и лицензии», ссылка fixthemap |
| Моё местоположение, режимы следования | implemented | `LocationClient` (LocationManager), `FollowMode`, разрешение по нажатию с пояснением; тест `MapViewModelTest` |
| Восстановление последнего вида карты | implemented | DataStore; тесты `MapViewModelTest`, `SettingsRepositoryTest` |
| Работа без сети | partial | офлайн-баннер, кэш стиля/ответов, ambient-кэш тайлов MapLibre, офлайн-подложка, свои пакеты MBTiles (строка ниже); тест `HttpGatewayTest` (устаревший кэш офлайн). Ограничение: без пакета новые районы без сети не появятся |
| Свои офлайн-карты (MBTiles) | implemented | «Ещё» → «Офлайн-карты»: выбор файла через SAF, копия в память приложения, строгая проверка SQLite/метаданных/формата тайлов, растровые и векторные (OpenMapTiles) пакеты, «только без сети» или «всегда», атрибуция пакета на карте, удаление; `A/data/offline/`, `DT/offline/`; тесты `OfflineMapsTest`, `OfflinePackageStoreTest` (реальный SQLite), `OfflineMapsViewModelTest`, `MapViewModelTest`; на эмуляторе синтетический пакет отрисован (`scripts/device-smoke.sh`) |
| Скачивание офлайн-карт регионов | provider-required | публичный OpenFreeMap не для массовой загрузки; есть управление кэшем (лимит, очистка) |
| Измерение расстояния/площади | implemented | инструмент «Измерить расстояние»; `GeoMath`, тест `MapViewModelTest` |

## Поиск и места

| Возможность KakaoMap | Статус | Доказательство / ограничения |
|---|---|---|
| Поиск мест и адресов | partial | Nominatim по кнопке «Найти»: сначала рядом с картой (`bounded=1`, по расстоянию), затем по всему миру (`PlaceSearchUseCase`, `DT/nominatim/NominatimGeocoder.kt`); тесты `UseCaseTest`, `SearchViewModelTest`, `NominatimTest`; качество = покрытие OSM (русских названий корейских мест мало) |
| Подсказки при вводе | partial | локальные (история, избранное, «Дом/Работа», категории, координаты) + необязательный Photon-совместимый сервис, который пользователь указывает сам (по умолчанию выключен; от 3 символов, пауза 450 мс, ≤ 2 запросов/с, позиция округляется до ~1 км, атрибуция). Nominatim никогда не получает текст при вводе, хосты OSMF для подсказок запрещены; тесты `PhotonTest`, `SearchViewModelTest`. Готового бесплатного сервиса по умолчанию нет |
| Недавние запросы, очистка | implemented | Room, удаление по одному и целиком; тесты `RoomRepositoriesTest`, `SearchViewModelTest` |
| Обратное геокодирование (долгое нажатие) | implemented | тест `MapViewModelTest` (найдено/не найдено/ошибка) |
| Категории рядом (еда, кафе, больницы, аптеки, АЗС, парковки, станции, магазины, жильё, достопримечательности) | implemented | радиус 2 км от текущего местоположения (иначе от центра карты): Nominatim `q=[key=value] lat,lon` (поиск рядом с точкой, ближайшие первыми; проверено на живом API 2026-09-28) + `bounded` квадрат вокруг круга, Overpass — `around:2000`; клиентский фильтр Haversine ≤ 2000 м и сортировка по расстоянию (`D/usecase/NearbySearchUseCase.kt`), круг 2 км на карте во время поиска, пустое состояние; тесты `UseCaseTest` (1 999/2 000/2 001 м), `MapViewModelTest`, `NominatimTest` |
| Карточка места: названия, тип, адрес, контакты, часы работы | implemented | `A/ui/place/PlaceSheet.kt`; ссылки только http(s)/tel/mailto; тест `ComposeScreensTest` |
| Отзывы, рейтинги, фото, меню | out-of-scope | нет открытого источника; вместо этого ссылка «Сообщить об ошибке на карте» |
| Поделиться местом | implemented | Android Sharesheet: текст + ссылка OSM + `rusmap://place`; тест `SearchAndLinksTest` |

## Маршруты и навигация

| Возможность KakaoMap | Статус | Доказательство / ограничения |
|---|---|---|
| Маршрут на автомобиле | partial | FOSSGIS OSRM, **без учёта пробок**, без SLA; тест `OsrmTest` на записанном ответе |
| Пешком и на велосипеде | implemented | FOSSGIS `routed-foot`/`routed-bike`; качество = данные OSM |
| Промежуточные точки | implemented | до 3; альтернативы при них отключаются (ограничение OSRM); тест `UseCaseTest` |
| Альтернативные маршруты, «быстрее/короче» | implemented | `RouteSelection`; тесты `RouteLogicTest`, `RouteViewModelTest`, `ComposeScreensTest` |
| Показ маршрута целиком на карте | implemented | камера охватывает выбранный маршрут автоматически и по кнопке «Показать весь маршрут»; `fitIntoView`, тест `MapLayoutMathTest` |
| Пошаговые указания на русском | implemented | `RussianInstructionBuilder`; тест `RouteLogicTest` |
| Без платных дорог / магистралей / паромов | provider-required | FOSSGIS отвечает `InvalidValue` на `exclude` (проверено) → переключатели видимо выключены с пояснением; тест `ComposeScreensTest` |
| Пошаговая навигация по GPS | partial | **реальная навигация по местоположению** (`GuidanceEngine`, `FixAssessor`, `NavigationViewModel`): проекция на маршрут с учётом направления на встречных участках, манёвры, оставшиеся путь и время, русский голос, сход с маршрута с гистерезисом, перестроение с интервалом/увеличением паузы/лимитом, контроль сигнала, пауза, восстановление после гибели процесса; тесты `GuidanceTest`, `LiveNavigationViewModelTest`, на эмуляторе — прогресс по координатам `geo fix`. Ограничения: **только при открытом приложении** (фоновой навигации нет), без полос, камер и ограничений скорости, на реальном устройстве не проверялась. Предпросмотр-симуляция сохранена отдельно |
| Голосовые подсказки | partial | интерфейс `VoiceGuide` + системный TTS (ru-RU), если голос установлен |
| Перестроение маршрута | implemented | в навигации по GPS и в симуляции: ≥ 3 точных фикса и ≥ 5 с вне маршрута, не чаще 1 раза в 15 с, пауза удваивается после ошибок, не более 6 за 10 минут; перестроение не отменяет само себя; тесты `GuidanceTest`, `LiveNavigationViewModelTest`, `NavigationViewModelTest` |
| Поделиться маршрутом, диплинки | implemented | `rusmap://route`, `geo:`; тесты `SearchAndLinksTest`, `AppViewModelTest` |
| Маршруты на общественном транспорте | provider-required | `TransitProvider`; без поставщика — «Требуется поставщик данных»; демо — вымышленные линии; тесты `DemoProvidersTest`, `RouteViewModelTest` |
| Прибытие автобусов/метро | provider-required | `TransitProvider.arrivals`; демо — по интервалам вымышленных линий |
| Уведомления о перебоях | provider-required | `TransitProvider.serviceAlerts`; демо с пометкой «ДЕМО» |
| Схема метро | out-of-scope | требует прав на схемы; не показывается |
| Пробки | provider-required | `TrafficProvider`; демо — условная раскраска построенного маршрута с пометкой «ДЕМО» |
| Светофоры на карте (положение) | implemented | OpenStreetMap `highway=traffic_signals` (с z14) и регулируемые переходы `crossing=traffic_signals` (с z16, свой значок) через Overpass по тайлам z14 (до 12 на запрос), пауза и отмена устаревших запросов, кэш на неделю, резервные серверы и переключение при странице перегрузки; значок `TrafficLightGlyph` — корпус, три тёмные линзы, «?» (фазы нет), над дорогами и под подписями, кластеры; статус слоя на карте (`SignalLayerStatusChip`: выключено/приблизьте/загрузка/N/в OSM нет/ошибка + действие); карточка по нажатию (OSM, сигнал неизвестен, ссылка на узел); диагностика запроса в настройках; тесты `OverpassStaticSignalTest`, `BrowseSignalsTest`, `TrafficSignalsViewModelTest`, `SignalLayerUiTest`, `TrafficLightSymbolTest` (пиксели, контраст, golden) |
| Государственные границы | implemented | `BoundaryLayers`: страны — линия с ореолом на всех масштабах (день/ночь), спорные — пунктир, морские — точки, регионы/районы слабее; во всех стилях (выбранные по имени сохраняют свои цвета, `StylePainter.borders`) и в векторных офлайн-пакетах; тесты `BoundaryLayersTest` (фильтры, масштабы, контраст, стили по имени), `MapViewModelTest` |
| Светофоры с таймером (фаза и секунды до смены) | provider-required | только живые SPaT Seoul T-DATA с ключом пользователя (`DT/signal/SeoulSignalProvider.kt`), TTL 5 с, без экстраполяции следующей фазы; при ведении — сигнал «прямо» подхода по курсу, при просмотре карты — все достоверные подходы перекрёстка у центра, каждый у своего рукава; маркер — тот же значок светофора, горит только линза фазы, секунды рядом только если источник их дал; LOD, a11y-описание; без ключа ничего не показывается, демо-данных нет (фейк — только в debug-сборке); тесты `SignalTimingTest`, `SeoulSignalTest`, `TrafficSignalsViewModelTest`, `SignalMarkersTest`; исследование — `docs/traffic-signals-research.md` |
| Такси, парковки онлайн, цены на топливо, CCTV, прокат велосипедов | out-of-scope | нет открытых данных без ключей |

## Roadview, помещения

| Возможность KakaoMap | Статус | Доказательство / ограничения |
|---|---|---|
| Roadview (панорамы улиц) | provider-required | `PanoramaProvider`; демо — синтетическая сцена с водяным знаком «не фотография»; изображения Kakao не используются |
| Планы помещений | provider-required | `IndoorProvider`; демо — вымышленный «Демо-ТЦ», не привязанный к реальному месту |

## Личные данные

| Возможность KakaoMap | Статус | Доказательство / ограничения |
|---|---|---|
| Избранное с папками | implemented | группы с цветом и значком, заметки, фильтр, отмена удаления; тесты `FavoritesViewModelTest`, `RoomRepositoriesTest` |
| «Дом» и «Работа» | implemented | Room `shortcuts`; тесты `RoomRepositoriesTest`, `FavoritesViewModelTest` |
| История поиска и маршрутов | implemented | удаление по одному и целиком, лимит 500, офлайн-просмотр сохранённого маршрута; тесты `RoomRepositoriesTest`, `RouteViewModelTest` |
| Синхронизация через аккаунт | out-of-scope | аккаунтов нет; перенос — экспорт/импорт JSON |
| Экспорт/импорт данных | implemented | формат `rusmap-user-data` v1, SAF, строгая проверка, предпросмотр; тесты `UserDataJsonTest`, `DataTransferViewModelTest`, `RoomRepositoriesTest` |
| Обмен GPX | implemented | экспорт избранного (точки) и сохранённых маршрутов (треки), импорт GPX 1.0/1.1 только с объединением; документы с DOCTYPE/сущностями отклоняются, лимиты размера и количества, проверка координат; `DT/gpx/`; тесты `GpxTest`, `DataTransferViewModelTest` |
| Настройки (тема, единицы, приватность, кэш, демо) | implemented | `A/ui/settings/MoreScreen.kt`; тест `SettingsViewModelTest` |
| Смена поставщиков без обновления | implemented | «Поставщики данных», только https; тесты `SettingsViewModelTest`, `EndpointAndStyleLoaderTest` |

## Качество

| Требование | Статус | Доказательство |
|---|---|---|
| Русский интерфейс | implemented | все строки в `values/strings.xml` на русском; тест `ResourcesTest` |
| Телефон и планшет | implemented | телефон: плавающие панели над картой; от 840 dp — боковая панель (поиск/место, маршрут, избранное, транспорт) рядом с картой и навигационная рейка (`A/ui/AdaptiveLayout.kt`); тесты `AdaptiveLayoutTest` (в т. ч. Robolectric с размерами окна), проверка на эмуляторе с профилем планшета |
| Доступность | partial | описания для кнопок-значков, роли переключателей и радиокнопок, заголовки, живые области в навигации (манёвр, состояние GPS), `paneTitle` боковой панели; ручная проверка с TalkBack на устройстве не проводилась |
| Без телеметрии и рекламы | implemented | нет таких зависимостей; `PRIVACY.md` |
| Проверка на устройстве | partial | автоматическая проверка на эмуляторе Android 16 (образ ATD API 36, KVM) — профили телефона (1080×2400) и планшета (1280×800 dp, две панели): установка, запуск, онбординг, раскладка, диплинк, поиск «аптека» рядом с картой (публичный Nominatim), маршрут, навигация по координатам эмулятора до прибытия, офлайн-пакет; итоговые прогоны на финальном APK прошли (`scripts/device-smoke.sh`, отчёты в `.autonomous/device-smoke/`, итоги в `FINAL_REPORT.md`, раздел 13). На программной графике эмулятора MapLibre рисует символьные слои (подписи, значки меток) неверно. На реальных устройствах не проверялось |
