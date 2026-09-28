package com.alex.rusmap.core.data.osm

import com.alex.rusmap.core.domain.model.PoiCategory

/** Russian labels for common OSM `key=value` classifications, and mapping to quick-search categories. */
object OsmTagLabels {
    private val labels: Map<String, String> = mapOf(
        "amenity/restaurant" to "Ресторан", "amenity/fast_food" to "Фастфуд", "amenity/food_court" to "Фудкорт",
        "amenity/cafe" to "Кафе", "amenity/bar" to "Бар", "amenity/pub" to "Паб", "amenity/ice_cream" to "Мороженое",
        "amenity/hospital" to "Больница", "amenity/clinic" to "Клиника", "amenity/doctors" to "Врач",
        "amenity/dentist" to "Стоматология", "amenity/pharmacy" to "Аптека", "amenity/veterinary" to "Ветклиника",
        "amenity/fuel" to "АЗС", "amenity/charging_station" to "Зарядная станция", "amenity/parking" to "Парковка",
        "amenity/parking_entrance" to "Въезд на парковку", "amenity/bicycle_parking" to "Велопарковка",
        "amenity/bicycle_rental" to "Прокат велосипедов", "amenity/car_rental" to "Прокат автомобилей",
        "amenity/taxi" to "Стоянка такси", "amenity/bus_station" to "Автовокзал", "amenity/ferry_terminal" to "Паромный терминал",
        "amenity/bank" to "Банк", "amenity/atm" to "Банкомат", "amenity/bureau_de_change" to "Обмен валюты",
        "amenity/post_office" to "Почта", "amenity/police" to "Полиция", "amenity/fire_station" to "Пожарная часть",
        "amenity/townhall" to "Мэрия", "amenity/courthouse" to "Суд", "amenity/embassy" to "Посольство",
        "amenity/school" to "Школа", "amenity/kindergarten" to "Детский сад", "amenity/university" to "Университет",
        "amenity/college" to "Колледж", "amenity/library" to "Библиотека", "amenity/library_dropoff" to "Пункт возврата книг",
        "amenity/place_of_worship" to "Место поклонения", "amenity/theatre" to "Театр", "amenity/cinema" to "Кинотеатр",
        "amenity/arts_centre" to "Центр искусств", "amenity/community_centre" to "Общественный центр",
        "amenity/marketplace" to "Рынок", "amenity/toilets" to "Туалет", "amenity/drinking_water" to "Питьевая вода",
        "amenity/shelter" to "Укрытие", "amenity/nightclub" to "Ночной клуб", "amenity/karaoke_box" to "Караоке",
        "shop/supermarket" to "Супермаркет", "shop/convenience" to "Магазин у дома", "shop/mall" to "Торговый центр",
        "shop/department_store" to "Универмаг", "shop/bakery" to "Пекарня", "shop/clothes" to "Одежда",
        "shop/shoes" to "Обувь", "shop/electronics" to "Электроника", "shop/mobile_phone" to "Салон связи",
        "shop/books" to "Книжный магазин", "shop/cosmetics" to "Косметика", "shop/hairdresser" to "Парикмахерская",
        "shop/beauty" to "Салон красоты", "shop/optician" to "Оптика", "shop/florist" to "Цветы",
        "shop/gift" to "Сувениры", "shop/greengrocer" to "Овощи и фрукты", "shop/butcher" to "Мясная лавка",
        "shop/alcohol" to "Алкомаркет", "shop/car" to "Автосалон", "shop/car_repair" to "Автосервис",
        "shop/bicycle" to "Веломагазин", "shop/laundry" to "Прачечная", "shop/dry_cleaning" to "Химчистка",
        "tourism/hotel" to "Отель", "tourism/hostel" to "Хостел", "tourism/guest_house" to "Гостевой дом",
        "tourism/motel" to "Мотель", "tourism/apartment" to "Апартаменты", "tourism/camp_site" to "Кемпинг",
        "tourism/attraction" to "Достопримечательность", "tourism/museum" to "Музей", "tourism/gallery" to "Галерея",
        "tourism/viewpoint" to "Смотровая площадка", "tourism/information" to "Туристическая информация",
        "tourism/artwork" to "Произведение искусства", "tourism/zoo" to "Зоопарк", "tourism/theme_park" to "Парк развлечений",
        "tourism/aquarium" to "Аквариум", "tourism/picnic_site" to "Место для пикника",
        "railway/station" to "Железнодорожная станция", "railway/halt" to "Остановочный пункт",
        "railway/subway_entrance" to "Вход в метро", "railway/tram_stop" to "Трамвайная остановка",
        "railway/platform" to "Платформа", "public_transport/station" to "Станция",
        "public_transport/stop_position" to "Остановка", "public_transport/platform" to "Платформа остановки",
        "highway/bus_stop" to "Автобусная остановка", "highway/residential" to "Улица", "highway/primary" to "Магистраль",
        "highway/secondary" to "Улица", "highway/tertiary" to "Улица", "highway/trunk" to "Шоссе",
        "highway/motorway" to "Автомагистраль", "highway/pedestrian" to "Пешеходная улица", "highway/footway" to "Тротуар",
        "highway/cycleway" to "Велодорожка", "highway/service" to "Проезд", "highway/unclassified" to "Дорога",
        "aeroway/aerodrome" to "Аэропорт", "aeroway/terminal" to "Терминал аэропорта",
        "leisure/park" to "Парк", "leisure/garden" to "Сад", "leisure/playground" to "Детская площадка",
        "leisure/sports_centre" to "Спортивный центр", "leisure/stadium" to "Стадион", "leisure/pitch" to "Спортплощадка",
        "leisure/fitness_centre" to "Фитнес-клуб", "leisure/swimming_pool" to "Бассейн",
        "historic/monument" to "Памятник", "historic/memorial" to "Мемориал", "historic/castle" to "Замок",
        "historic/palace" to "Дворец", "historic/ruins" to "Руины", "historic/archaeological_site" to "Археологический памятник",
        "natural/peak" to "Вершина", "natural/water" to "Водоём", "natural/beach" to "Пляж", "natural/wood" to "Лес",
        "waterway/river" to "Река", "place/city" to "Город", "place/town" to "Город", "place/village" to "Село",
        "place/hamlet" to "Деревня", "place/suburb" to "Район", "place/quarter" to "Квартал",
        "place/neighbourhood" to "Микрорайон", "place/island" to "Остров", "place/state" to "Регион",
        "place/province" to "Провинция", "place/country" to "Страна", "boundary/administrative" to "Административная единица",
        "building/yes" to "Здание", "building/apartments" to "Жилой дом", "building/house" to "Дом",
        "building/commercial" to "Коммерческое здание", "building/office" to "Офисное здание",
        "office/company" to "Офис компании", "office/government" to "Госучреждение",
    )

    private val keyLabels = mapOf(
        "amenity" to "Объект инфраструктуры", "shop" to "Магазин", "tourism" to "Туризм", "leisure" to "Досуг",
        "historic" to "Исторический объект", "office" to "Офис", "building" to "Здание", "highway" to "Дорога",
        "railway" to "Железная дорога", "place" to "Населённый пункт", "natural" to "Природный объект",
    )

    /** [tags] refine the label where the main tag is too broad (a subway station is tagged railway=station). */
    fun label(key: String?, value: String?, tags: Map<String, String> = emptyMap()): String? {
        if (key.isNullOrBlank()) return null
        if (("$key/$value" == "railway/station" || "$key/$value" == "public_transport/station") &&
            (tags["station"] == "subway" || tags["subway"] == "yes")
        ) {
            return SUBWAY_STATION
        }
        labels["$key/$value"]?.let { return it }
        return keyLabels[key]
    }

    private const val SUBWAY_STATION = "Станция метро"

    fun category(key: String?, value: String?): PoiCategory? = when ("$key/$value") {
        "amenity/restaurant", "amenity/fast_food", "amenity/food_court" -> PoiCategory.FOOD
        "amenity/cafe" -> PoiCategory.CAFE
        "amenity/hospital", "amenity/clinic" -> PoiCategory.HOSPITAL
        "amenity/pharmacy" -> PoiCategory.PHARMACY
        "amenity/fuel" -> PoiCategory.FUEL
        "amenity/parking" -> PoiCategory.PARKING
        "railway/station", "railway/halt", "railway/subway_entrance", "highway/bus_stop",
        "public_transport/station", "amenity/bus_station" -> PoiCategory.TRANSIT
        "shop/supermarket", "shop/convenience", "shop/mall", "shop/department_store" -> PoiCategory.SHOPPING
        "tourism/hotel", "tourism/hostel", "tourism/guest_house", "tourism/motel" -> PoiCategory.ACCOMMODATION
        "tourism/attraction", "tourism/museum", "tourism/viewpoint", "tourism/gallery" -> PoiCategory.ATTRACTION
        else -> null
    }

    /** Nominatim special phrase used for an amenity-only bounded search (verified against the public API). */
    fun nominatimPhrase(category: PoiCategory): String = when (category) {
        PoiCategory.FOOD -> "[restaurant]"
        PoiCategory.CAFE -> "[cafe]"
        PoiCategory.HOSPITAL -> "[hospital]"
        PoiCategory.PHARMACY -> "[pharmacy]"
        PoiCategory.FUEL -> "[fuel]"
        PoiCategory.PARKING -> "[parking]"
        PoiCategory.TRANSIT -> "[railway station]"
        PoiCategory.SHOPPING -> "[supermarket]"
        PoiCategory.ACCOMMODATION -> "[hotel]"
        PoiCategory.ATTRACTION -> "[attraction]"
    }

    /**
     * The main OSM tag of a category (`key=value`), used by Nominatim's search near a point; the same places as
     * [nominatimPhrase] names.
     */
    fun osmTag(category: PoiCategory): String = when (category) {
        PoiCategory.FOOD -> "amenity=restaurant"
        PoiCategory.CAFE -> "amenity=cafe"
        PoiCategory.HOSPITAL -> "amenity=hospital"
        PoiCategory.PHARMACY -> "amenity=pharmacy"
        PoiCategory.FUEL -> "amenity=fuel"
        PoiCategory.PARKING -> "amenity=parking"
        PoiCategory.TRANSIT -> "railway=station"
        PoiCategory.SHOPPING -> "shop=supermarket"
        PoiCategory.ACCOMMODATION -> "tourism=hotel"
        PoiCategory.ATTRACTION -> "tourism=attraction"
    }

    /** Overpass tag filters for the optional Overpass adapter. */
    fun overpassFilters(category: PoiCategory): List<String> = when (category) {
        PoiCategory.FOOD -> listOf("[\"amenity\"~\"^(restaurant|fast_food|food_court)$\"]")
        PoiCategory.CAFE -> listOf("[\"amenity\"=\"cafe\"]")
        PoiCategory.HOSPITAL -> listOf("[\"amenity\"~\"^(hospital|clinic)$\"]")
        PoiCategory.PHARMACY -> listOf("[\"amenity\"=\"pharmacy\"]")
        PoiCategory.FUEL -> listOf("[\"amenity\"=\"fuel\"]")
        PoiCategory.PARKING -> listOf("[\"amenity\"=\"parking\"]")
        PoiCategory.TRANSIT -> listOf("[\"railway\"~\"^(station|halt)$\"]", "[\"highway\"=\"bus_stop\"]")
        PoiCategory.SHOPPING -> listOf("[\"shop\"~\"^(supermarket|convenience|mall|department_store)$\"]")
        PoiCategory.ACCOMMODATION -> listOf("[\"tourism\"~\"^(hotel|hostel|guest_house|motel)$\"]")
        PoiCategory.ATTRACTION -> listOf("[\"tourism\"~\"^(attraction|museum|viewpoint|gallery)$\"]")
    }

    /** Only http(s) links from OSM tags may be opened by the app. */
    fun safeWebUrl(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2048 } ?: return null
        val withScheme = if (value.startsWith("www.", ignoreCase = true)) "https://$value" else value
        val scheme = withScheme.substringBefore("://", "").lowercase()
        return if (scheme == "https" || scheme == "http") withScheme else null
    }

    /** Keeps phone numbers dialable: digits, spaces, +, -, (, ), separated by `;` in OSM. */
    fun safePhone(raw: String?): String? {
        val first = raw?.split(';')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return first.takeIf { it.length <= 40 && it.all { c -> c.isDigit() || c in " +-(). " } }
    }
}
