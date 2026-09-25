# ARCHITECTURE — устройство RusMap

## Модули и направления зависимостей

```
:app (Android, Compose, Room, DataStore, MapLibre)
  ├── :core:data (Kotlin/JVM: OkHttp, kotlinx.serialization)
  │     └── :core:domain
  └── :core:domain (чистый Kotlin: модели, контракты, логика; только kotlinx-coroutines)
```

| Модуль | Отвечает за | Не знает о |
|---|---|---|
| `:core:domain` | модели (`Place`, `Route`, `TransitItinerary`…), контракты поставщиков (`Geocoder`, `PoiProvider`, `RouteProvider`, `TransitProvider`, `TrafficProvider`, `PanoramaProvider`, `IndoorProvider`), контракты репозиториев, модель ошибок `AppError`/`Outcome`, геометрия, polyline, русское форматирование, инструкции манёвров, прогресс по маршруту, симулятор, политика перестроения, ограничитель частоты, TTL-кэш, локальные подсказки, диплинки, сценарии (`PlanRouteUseCase`, `NearbySearchUseCase`) | Android, OkHttp, конкретных поставщиков |
| `:core:data` | HTTP-шлюз, адаптеры Nominatim / OSRM / Overpass, локализация и разбор стилей, офлайн-подложка, валидатор адресов, формат экспорта/импорта JSON, демо-поставщики и `ProviderRequired`, каталог атрибуций | Android |
| `:app` | Room (схема v2 + миграция), DataStore, репозитории, реестр поставщиков, геолокация, сеть/кэши, TTS, SAF, MapLibre, Compose UI, ViewModel | — |

Граница проверяется компилятором: `:core:*` — JVM-модули без Android SDK. Общие тестовые фейки лежат в
`core/domain/src/testFixtures` и подключаются в тесты `:core:data` и `:app`.

## Потоки данных

```
Compose-экран ──события──▶ ViewModel ──▶ UseCase / Provider (через ProviderSource) ──▶ HttpGateway ──▶ сеть/кэш
      ▲                      │    └────▶ Repository (Room/DataStore)
      └──── StateFlow<UiState> ◀┘
```

- **Состояние:** каждый ViewModel публикует один `StateFlow<…UiState>`; одноразовые события — через `Channel`
  (запрос разрешения геолокации, координаты из поиска) или «сообщение в состоянии» с `onMessageShown()`.
- **Ошибки:** адаптеры возвращают `Outcome.Success(value, origin)` / `Outcome.Failure(AppError)`; исключения
  преобразует `outcomeOf`/`HttpGateway`, `CancellationException` всегда пробрасывается. Тексты ошибок на русском
  формирует UI (`ui/common/Text.kt: errorMessage`).
- **Происхождение данных:** `DataOrigin.LIVE | CACHED | DEMO`. UI помечает кэш («из кэша») и демо («ДЕМО»).
  `FeatureAvailability.Live | DemoOnly | ProviderRequired` определяет, что показывает экран.
- **DI:** небольшой явный контейнер `di/AppContainer.kt` (ленивые синглтоны), фабрики ViewModel —
  `ui/common/ViewModels.kt`. Hilt/Koin не используются (меньше кодогенерации и памяти, проще сборка).

## Сеть, лимиты и кэш

- `HttpClients.create()` — OkHttp с таймаутами (10/20/20/30 с), идентифицирующим User-Agent, дисковым кэшем 20 МБ и
  `ApiCacheInterceptor`, задающим время жизни ответов API по пути (`/search`,`/reverse` — 24 ч, `/route/v1/` — 1 ч,
  `/interpreter` — 30 мин, `/styles/` — 12 ч).
- `HttpGateway.get()`: свежий ответ из кэша → без сети и без лимитера; иначе ожидание слота `RateLimiter`, запрос;
  HTTP 429 → «остывание» лимитера (Retry-After или 60 с) и `AppError.RateLimited`; сбой сети → устаревшая копия из
  кэша с `DataOrigin.CACHED` или `AppError.Network/Timeout`; тело ограничено 4 МБ; отмена корутины отменяет вызов.
- `RateLimiter` — по одному на хост (общий для всех адаптеров одного сервиса, переживает смену адресов):
  Nominatim 1,1 с, OSRM 1,1 с, Overpass 5 с; при очереди дольше 5 с — быстрый отказ, а не накопление запросов.
- `TtlLruCache` в адаптерах (Nominatim 6 ч / 200 записей, OSRM 10 мин / 30, Overpass 30 мин / 50).
- MapLibre получает отдельный OkHttp-клиент (`createForMap`) с тем же User-Agent, без дополнительного HTTP-кэша
  (у MapLibre свой ambient-кэш) и без изменения заголовков кэширования тайлов.

## Карта

- `ui/map/MapLibreHost.kt` встраивает `org.maplibre.android.maps.MapView` (пакет `android-sdk-opengl`) через
  `AndroidView`, сам управляет жизненным циклом (`onStart/onResume/onPause/onStop/onDestroy` по событиям Lifecycle и
  при уходе из композиции) и получает всё состояние параметрами. Камера — команды с уникальным id
  (`CameraCommand`), подтверждаемые `onCameraCommandApplied`, чтобы пересозданная карта их не повторяла.
- Стиль: `MapViewModel` выбирает URL (`MapStyles`), `MapStyleLoader` скачивает JSON, `StyleLocalizer` переписывает
  `text-field` (русское + местное название; строки улиц — одно название), `StyleInspector` находит источник
  зданий. При ошибке — `OfflineFallbackStyle` (сетка координат) и баннер; при появлении сети — повторная загрузка.
- Слои приложения (`MapOverlays`) пересоздаются после каждой загрузки стиля: маршрут (+альтернативы, демо-пробки),
  точки маршрута, результаты (иконки-булавки, нарисованные в коде), выбранное место, избранное (цвет группы),
  измерение, позиция симуляции, 3D-здания (`fill-extrusion` по `render_height`, если в стиле нет своего).
- Геолокация: `LocationClient` (LocationManager; только в foreground и после разрешения) → `MapViewModel` →
  `LocationComponent.forceLocationUpdate`; режимы следования: нет → следовать (север вверху) → по компасу.

## Маршруты и навигация-предпросмотр

- `RouteViewModel`: точки (своя позиция, место, точка на карте, избранное, «Дом/Работа», история), режимы
  Авто/Пешком/Велосипед/Транспорт, опции по `RouteCapabilities` (неподдерживаемые — выключены с пояснением),
  альтернативы (`RouteSelection`: сортировка, дедупликация, «Быстрее/Короче»), история, демо-пробки.
- `PlanRouteUseCase` проверяет запрос по возможностям поставщика **до** сети (режим, число промежуточных точек,
  ограничения, совпадающие точки); альтернативы отключаются при промежуточных точках (ограничение OSRM).
- `OsrmParser` превращает манёвры OSRM в русские инструкции (`RussianInstructionBuilder`); для озвучивания корейские
  названия улиц опускаются.
- `NavigationViewModel`: `RouteSimulator` двигает виртуальную точку вдоль линии, `RouteProgressTracker` сопоставляет
  позицию с маршрутом (устойчиво к «туда-обратно»), подсказки «Через 300 метров …» через интерфейс `VoiceGuide`
  (`AndroidVoiceGuide` — системный TTS). «Сымитировать отклонение» смещает точку на 120 м → три позиции вне
  маршрута → `RerouteDecider` (не чаще раза в 15 с) → новый маршрут у поставщика. Живая пошаговая GPS-навигация
  не заявляется.

## Хранение данных

- Room `RusMapDatabase` v2: `favorite_groups`, `favorite_places` (FK → группы, `SET NULL`), `shortcuts`,
  `search_history`, `route_history` (+`viaJson` с v2). Схемы экспортируются в `app/schemas/`; миграция 1→2 —
  `data/local/Migrations.kt`, проверяется тестом, который собирает БД v1 из `1.json` и открывает её текущим Room.
- История ограничена 500 записями, повторный запрос поднимается наверх (дедупликация).
- `DataStoreSettingsRepository`: настройки и последнее положение камеры; неизвестные значения → значения по умолчанию.
- Экспорт/импорт: `UserDataJson` (формат `rusmap-user-data`, версия 1) — строгая проверка (неизвестные поля,
  версии, диапазоны координат, длины строк, даты, ссылки на группы, дубликаты id, polyline, лимит 5 МБ, сообщения
  на русском), предпросмотр перед применением, режимы «объединить» (с пропуском дубликатов) и «заменить» —
  одной транзакцией (`RoomUserDataRepository`).

## Интерфейс

- Одна Activity (`MainActivity`, принудительно русская локаль), `RusMapApp` → онбординг или `MainScreen`.
- `MainScreen`: `NavigationSuiteScaffold` (нижняя панель на телефоне, боковая — на планшете) с вкладками Карта,
  Маршрут, Транспорт, Избранное, Ещё. Карта создаётся один раз и остаётся под всеми вкладками, поэтому переход
  между вкладками не перезагружает стиль. Поиск, выбор точки, предпросмотр навигации, панорама и планы помещений —
  полноэкранные слои над картой с собственной обработкой «Назад».
- Тексты — только в `res/values/strings.xml` (русский — язык по умолчанию); проверяется тестом.

## Тестирование

| Уровень | Где | Чем |
|---|---|---|
| Доменная логика | `core/domain/src/test` | JUnit, kotlinx-coroutines-test (виртуальное время), Turbine |
| Адаптеры | `core/data/src/test` | MockWebServer + записанные ответы (`fixtures/`), без публичной сети |
| ViewModel | `app/src/test/.../ui` | фейки из testFixtures, `MainDispatcherRule` |
| Room, миграция, Compose UI | `app/src/test` | Robolectric (среда API 35) |

Robolectric 4.17 требует Java 21 для сред API 36/37, а инструментарий проекта — JDK 17 (требование), поэтому
JVM-тесты интерфейса используют среду API 35 (`robolectric.properties`); compile/target SDK остаются 37.
Jar среды скачивается Gradle (зафиксирован в lock-файле) и используется в офлайн-режиме Robolectric.

## Сборка

- Gradle 9.7.1 (wrapper с SHA-256), AGP 9.4.1 со встроенным Kotlin 2.4.20, KSP 2.3.12, каталог версий
  `gradle/libs.versions.toml`, блокировка зависимостей (`*.lockfile`, включая classpath плагинов).
- Память: Kotlin компилируется внутри процесса Gradle (нет висящего Kotlin-daemon), задачи выполняются
  последовательно, `-Xmx2g` для Gradle и 1280 МБ для JVM тестов.
- Lint: `abortOnError`, проверка зависимостей (`checkDependencies`), без baseline.
