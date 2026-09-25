package com.alex.rusmap.core.domain.model

/** Quick-search categories shown as chips on the map. Russian labels live in the app resources. */
enum class PoiCategory {
    FOOD, CAFE, HOSPITAL, PHARMACY, FUEL, PARKING, TRANSIT, SHOPPING, ACCOMMODATION, ATTRACTION;

    /** Russian labels/synonyms used by local search suggestions (lower-case). */
    val russianKeywords: List<String>
        get() = when (this) {
            FOOD -> listOf("еда", "ресторан", "рестораны", "поесть", "фастфуд")
            CAFE -> listOf("кафе", "кофейня", "кофе")
            HOSPITAL -> listOf("больница", "больницы", "клиника", "поликлиника")
            PHARMACY -> listOf("аптека", "аптеки", "лекарства")
            FUEL -> listOf("азс", "заправка", "бензин", "топливо")
            PARKING -> listOf("парковка", "парковки", "стоянка")
            TRANSIT -> listOf("транспорт", "метро", "станция", "остановка", "автобус")
            SHOPPING -> listOf("магазин", "магазины", "супермаркет", "продукты", "покупки")
            ACCOMMODATION -> listOf("отель", "гостиница", "хостел", "жильё", "жилье", "ночлег")
            ATTRACTION -> listOf("достопримечательности", "достопримечательность", "музей", "туризм")
        }
}
