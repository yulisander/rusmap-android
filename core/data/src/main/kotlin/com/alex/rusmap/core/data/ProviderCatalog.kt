package com.alex.rusmap.core.data

import com.alex.rusmap.core.domain.provider.ProviderInfo

/** Attribution and usage-limit texts for every provider (shown on the licences screen, see PROVIDERS.md). */
object ProviderCatalog {
    const val OSM_ATTRIBUTION = "© Участники OpenStreetMap (ODbL)"
    const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
    const val OSM_FIX_THE_MAP_URL = "https://www.openstreetmap.org/fixthemap"

    val OPENFREEMAP = ProviderInfo(
        id = "openfreemap",
        displayName = "OpenFreeMap",
        attribution = "OpenFreeMap © OpenMapTiles, данные © участники OpenStreetMap",
        termsUrl = "https://openfreemap.org/",
        limitations = "Публичный сервис без ключей и лимитов, но без гарантий доступности (SLA). " +
            "Массовая загрузка регионов для офлайна не выполняется.",
    )

    val NOMINATIM = ProviderInfo(
        id = "nominatim",
        displayName = "Nominatim (OpenStreetMap Foundation)",
        attribution = OSM_ATTRIBUTION,
        termsUrl = "https://operations.osmfoundation.org/policies/nominatim/",
        limitations = "Не более 1 запроса в секунду, идентифицирующий User-Agent, обязательное кэширование. " +
            "Автодополнение при вводе запрещено — поиск выполняется по кнопке «Найти».",
    )

    val OSRM_FOSSGIS = ProviderInfo(
        id = "osrm-fossgis",
        displayName = "OSRM (FOSSGIS e.V., routing.openstreetmap.de)",
        attribution = OSM_ATTRIBUTION,
        termsUrl = "https://routing.openstreetmap.de/about.html",
        limitations = "Не более 1 запроса в секунду, без массовых запросов, без учёта пробок и без SLA. " +
            "Исключение платных дорог, магистралей и паромов сервером не поддерживается.",
    )

    val OVERPASS = ProviderInfo(
        id = "overpass",
        displayName = "Overpass API",
        attribution = OSM_ATTRIBUTION,
        termsUrl = "https://dev.overpass-api.de/overpass-doc/en/preface/commons.html",
        limitations = "Публичные экземпляры не предназначены для бэкенда приложений: используйте собственный сервер. " +
            "Выключено по умолчанию; не чаще 1 запроса в 5 секунд.",
    )

    val PHOTON = ProviderInfo(
        id = "photon",
        displayName = "Photon — подсказки при вводе (адрес задаёте вы)",
        attribution = "Подсказки: Photon, данные © участники OpenStreetMap (ODbL)",
        termsUrl = "https://github.com/komoot/photon",
        limitations = "Необязательный сервис, по умолчанию выключен. Подключайте только экземпляр, условия которого " +
            "разрешают запросы при каждом вводе (например, собственный сервер). Не чаще 2 запросов в секунду, запросы " +
            "от 3 символов, позиция для приоритета результатов округляется примерно до 1 км.",
    )

    val OSM_TRAFFIC_SIGNALS = ProviderInfo(
        id = "osm-traffic-signals",
        displayName = "Светофоры OpenStreetMap (Overpass API)",
        attribution = "Светофоры: © участники OpenStreetMap (ODbL), Overpass API",
        termsUrl = "https://dev.overpass-api.de/overpass-doc/en/preface/commons.html",
        limitations = "Только положение светофоров, без цвета и времени: светофоры для машин (с масштаба 14) и " +
            "регулируемые пешеходные переходы (с 16, свой значок). Запрашиваются тайлами, с паузой после движения карты, " +
            "не чаще 1 запроса в 5 секунд на сервер; хранятся на устройстве неделю. Покрытие зависит от разметки " +
            "OpenStreetMap: где светофоры не отмечены, их нет и на карте.",
    )

    val SEOUL_TDATA_SIGNALS = ProviderInfo(
        id = "seoul-tdata-signals",
        displayName = "Сигналы светофоров Сеула (T-DATA, C-ITS)",
        attribution = "Сигналы светофоров: Seoul T-DATA (서울교통빅데이터플랫폼), CC BY",
        termsUrl = "https://t-data.seoul.go.kr/userguide/trafficpolicy.do",
        limitations = "Нужен собственный бесплатный ключ T-DATA (ввод в «Ещё → Светофоры»). Ключ разработки — 1 000 " +
            "запросов в сутки, рабочий — 100 000; один запрос — один перекрёсток: впереди при ведении или у центра карты " +
            "при просмотре (масштаб 16+). Покрытие — перекрёстки C-ITS Сеула. Данные справочные: возможны задержки и " +
            "перерывы, таймер показывается только по свежим данным.",
    )

    val DEMO = ProviderInfo(
        id = "demo",
        displayName = "Демо-данные RusMap",
        attribution = "Вымышленные данные для демонстрации интерфейса",
        termsUrl = "",
        limitations = "Не являются реальными данными. Не используйте для поездок.",
    )

    val all: List<ProviderInfo> = listOf(OPENFREEMAP, NOMINATIM, OSRM_FOSSGIS, OVERPASS, PHOTON, OSM_TRAFFIC_SIGNALS, SEOUL_TDATA_SIGNALS)
}
