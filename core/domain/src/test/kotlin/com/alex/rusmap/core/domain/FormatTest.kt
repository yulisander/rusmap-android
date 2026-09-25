package com.alex.rusmap.core.domain

import com.alex.rusmap.core.domain.format.CoordinateFormatter
import com.alex.rusmap.core.domain.format.DistanceFormatter
import com.alex.rusmap.core.domain.format.DurationFormatter
import com.alex.rusmap.core.domain.format.OpeningHoursFormatter
import com.alex.rusmap.core.domain.format.RussianPlural
import com.alex.rusmap.core.domain.model.CoordinateFormat
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.UnitSystem
import org.junit.Test
import kotlin.test.assertEquals

class FormatTest {
    @Test
    fun `russian plural forms`() {
        val forms = listOf(1L, 2L, 5L, 11L, 12L, 21L, 22L, 25L, 101L, 111L).map { RussianPlural.select(it, "минута", "минуты", "минут") }
        assertEquals(
            listOf("минута", "минуты", "минут", "минут", "минут", "минута", "минуты", "минут", "минута", "минут"),
            forms,
        )
    }

    @Test
    fun `metric distances`() {
        assertEquals("0 м", DistanceFormatter.format(0.0))
        assertEquals("40 м", DistanceFormatter.format(42.0))
        assertEquals("850 м", DistanceFormatter.format(851.0))
        assertEquals("1 км", DistanceFormatter.format(998.0))
        assertEquals("1,2 км", DistanceFormatter.format(1234.0))
        assertEquals("9,9 км", DistanceFormatter.format(9_940.0))
        assertEquals("15 км", DistanceFormatter.format(15_300.0))
        assertEquals("0 м", DistanceFormatter.format(Double.NaN))
    }

    @Test
    fun `imperial distances`() {
        assertEquals("330 фт", DistanceFormatter.format(100.0, UnitSystem.IMPERIAL))
        assertEquals("1 ми", DistanceFormatter.format(1609.344, UnitSystem.IMPERIAL))
        assertEquals("3,1 ми", DistanceFormatter.format(5000.0, UnitSystem.IMPERIAL))
        assertEquals("31 ми", DistanceFormatter.format(50_000.0, UnitSystem.IMPERIAL))
    }

    @Test
    fun `durations short and long`() {
        assertEquals("< 1 мин", DurationFormatter.format(30.0))
        assertEquals("1 мин", DurationFormatter.format(60.0))
        assertEquals("1 ч 5 мин", DurationFormatter.format(3900.0))
        assertEquals("2 ч", DurationFormatter.format(7200.0))
        assertEquals("1 д 1 ч", DurationFormatter.format(90_000.0))
        assertEquals("1 час 5 минут", DurationFormatter.formatLong(3900.0))
        assertEquals("2 минуты", DurationFormatter.formatLong(120.0))
        assertEquals("21 минута", DurationFormatter.formatLong(21 * 60.0))
        assertEquals("3 часа", DurationFormatter.formatLong(3 * 3600.0))
        assertEquals("меньше минуты", DurationFormatter.formatLong(10.0))
    }

    @Test
    fun `coordinates decimal and dms`() {
        val p = GeoPoint(37.5663, 126.9779)
        assertEquals("37.56630, 126.97790", CoordinateFormatter.format(p, CoordinateFormat.DECIMAL))
        assertEquals("37°33′58,7″ с. ш., 126°58′40,4″ в. д.", CoordinateFormatter.format(p, CoordinateFormat.DMS))
        assertEquals("33°52′07,7″ ю. ш., 151°12′33,5″ в. д.", CoordinateFormatter.dms(GeoPoint(-33.8688, 151.2093)))
        assertEquals("11°00′00,0″ с. ш., 0°00′00,0″ в. д.", CoordinateFormatter.dms(GeoPoint(10.99999999, 0.0)))
        assertEquals("40°42′46,1″ с. ш., 74°00′21,6″ з. д.", CoordinateFormatter.dms(GeoPoint(40.7128, -74.0060)))
    }

    @Test
    fun `opening hours are translated without interpretation`() {
        assertEquals(
            "Пн-Пт 09:00-18:00; Сб 10:00-14:00; Вс выходной",
            OpeningHoursFormatter.toRussian("Mo-Fr 09:00-18:00;Sa 10:00-14:00 ; Su off"),
        )
        assertEquals("Круглосуточно", OpeningHoursFormatter.toRussian("24/7"))
        assertEquals("Пн, Ср 10:00-12:00; праздники закрыто", OpeningHoursFormatter.toRussian("Mo,We 10:00-12:00; PH closed"))
    }
}
