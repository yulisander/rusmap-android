package com.alex.rusmap.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alex.rusmap.core.domain.error.AppError
import com.alex.rusmap.core.domain.model.GeoPoint
import com.alex.rusmap.core.domain.model.StaticSignal
import com.alex.rusmap.core.domain.model.StaticSignalKind
import com.alex.rusmap.core.domain.model.UnitSystem
import com.alex.rusmap.core.domain.provider.ServerAttempt
import com.alex.rusmap.core.domain.provider.ServerResult
import com.alex.rusmap.ui.map.StaticSignalFeature
import com.alex.rusmap.ui.map.StaticSignalTap
import com.alex.rusmap.ui.signals.SignalLayerStatusChip
import com.alex.rusmap.ui.signals.StaticLayerStatus
import com.alex.rusmap.ui.signals.StaticSignalCard
import com.alex.rusmap.ui.signals.serverAttemptText
import com.alex.rusmap.ui.signals.staticSignalDescription
import com.alex.rusmap.ui.signals.staticStatusText
import com.alex.rusmap.ui.theme.RusMapTheme
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * What the map says about the OpenStreetMap layer (the chip beside the scale bar) and about a tapped light (the card):
 * every state in words, with the one action that helps; the card never claims a colour or seconds.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "ru")
class SignalLayerUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun everyStateOfTheLayerIsSaidInWords() {
        val texts = mutableMapOf<String, String?>()
        compose.setContent {
            val resources = LocalResources.current
            mapOf(
                "hidden" to StaticLayerStatus.Hidden,
                "off" to StaticLayerStatus.Off,
                "zoom" to StaticLayerStatus.ZoomIn,
                "loading" to StaticLayerStatus.Loading,
                "one" to StaticLayerStatus.Shown(1, cached = false),
                "three" to StaticLayerStatus.Shown(3, cached = false),
                "many" to StaticLayerStatus.Shown(37, cached = true),
                "none" to StaticLayerStatus.NoneMapped(cached = false),
                "offline" to StaticLayerStatus.Failed(AppError.Network, retrying = true),
                "busy" to StaticLayerStatus.Failed(AppError.RateLimited(null), retrying = false),
                "server" to StaticLayerStatus.Failed(AppError.Http(502), retrying = false),
                "data" to StaticLayerStatus.Failed(AppError.Parse, retrying = false),
            ).forEach { (key, status) -> texts[key] = staticStatusText(resources, status) }
        }
        compose.waitForIdle()
        assertNull(texts["hidden"])
        assertEquals(
            mapOf(
                "off" to "Светофоры выключены",
                "zoom" to "Светофоры видны при приближении",
                "loading" to "Светофоры: загрузка…",
                "one" to "1 светофор OSM",
                "three" to "3 светофора OSM",
                "many" to "37 светофоров OSM · сохранённые",
                "none" to "Здесь в OSM нет светофоров",
                "offline" to "Светофоры: нет сети, повтор…",
                "busy" to "Светофоры: сервер OSM занят",
                "server" to "Светофоры: сервер OSM не ответил",
                "data" to "Светофоры: неверный ответ сервера",
            ),
            texts.filterKeys { it != "hidden" },
        )
    }

    @Test
    fun theChipOffersTheOneActionThatHelps() {
        var status: StaticLayerStatus by mutableStateOf(StaticLayerStatus.Off)
        val calls = mutableListOf<String>()
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                SignalLayerStatusChip(
                    status = status,
                    onEnable = { calls += "enable" },
                    onZoomIn = { calls += "zoom" },
                    onRetry = { calls += "retry" },
                    onOpenSettings = { calls += "settings" },
                )
            }
        }
        compose.onNodeWithText("Светофоры выключены").assertIsDisplayed()
        compose.onNodeWithText("Включить").performClick()
        status = StaticLayerStatus.ZoomIn
        compose.onNodeWithText("Показать").performClick()
        status = StaticLayerStatus.Failed(AppError.Network, retrying = false)
        compose.onNodeWithText("Повторить").performClick()
        status = StaticLayerStatus.Shown(12, cached = false)
        compose.onNodeWithText("12 светофоров OSM").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Повторить").fetchSemanticsNodes().size, "nothing to do: no button")
        compose.onNodeWithText("12 светофоров OSM").performClick()
        status = StaticLayerStatus.Hidden
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("светофор", substring = true).fetchSemanticsNodes().size, "far out: no chip")
        assertEquals(listOf("enable", "zoom", "retry", "settings"), calls)
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ru-w411dp-h914dp-xxhdpi")
    fun theChipsWordsWrapAndItsButtonKeepsItsWholeWidth() {
        // Emulator QA (release 0.2.1, zoom 12): «Светофоры видны при приближении» took the whole chip and the button's
        // word stood letter by letter in a column. With a large font too, the button keeps one line (and the words, three
        // lines here, are not cut off).
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, fontScale = 1.3f),
            ) {
                RusMapTheme(darkTheme = false) {
                    SignalLayerStatusChip(
                        status = StaticLayerStatus.ZoomIn,
                        onEnable = {}, onZoomIn = {}, onRetry = {}, onOpenSettings = {},
                        modifier = androidx.compose.ui.Modifier.widthIn(max = 290.dp),
                    )
                }
            }
        }
        val button = compose.onNodeWithText("Показать", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val words = compose.onNodeWithText("Светофоры видны при приближении", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val px = compose.onRoot().fetchSemanticsNode().layoutInfo.density.density
        assertTrue(button.height < 30 * px * 1.3f, "one line: ${button.height / px} dp high")
        assertTrue(button.width > 50 * px, "the whole word: ${button.width / px} dp wide")
        assertTrue(words.height < 4 * 20 * px * 1.3f, "at most three lines of words: ${words.height / px} dp")
    }

    @Test
    fun aTappedLightSaysWhatItIsAndThatItsSignalIsUnknown() {
        val at = GeoPoint(37.5638, 126.9767)
        var tap: StaticSignalTap by mutableStateOf(StaticSignalTap(StaticSignalKind.VEHICLE, 11277565408, 1, at))
        val opened = mutableListOf<Long>()
        var zoomed = 0
        var closed = 0
        compose.setContent {
            RusMapTheme(darkTheme = false) {
                Column { StaticSignalCard(tap, onClose = { closed++ }, onZoom = { zoomed++ }, onOpenOsm = { opened += it }) }
            }
        }
        compose.onNodeWithText("Светофор").assertIsDisplayed()
        compose.onNodeWithText("Отмечен в OpenStreetMap — только положение.").assertIsDisplayed()
        compose.onNodeWithText("Цвет сигнала и секунды неизвестны", substring = true).assertIsDisplayed()
        compose.onNodeWithText("© участники OpenStreetMap (ODbL)").assertIsDisplayed()
        compose.onNodeWithText("Открыть в OpenStreetMap").performClick()
        assertEquals(listOf(11277565408L), opened)
        assertEquals(0, compose.onAllNodesWithText("Показать все").fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription("Закрыть").performClick()
        assertEquals(1, closed)

        tap = StaticSignalTap(StaticSignalKind.VEHICLE, null, 3, at)
        compose.onNodeWithText("Светофоры рядом: 3").assertIsDisplayed()
        compose.onNodeWithText("Показать все").performClick()
        assertEquals(1, zoomed)
        assertEquals(0, compose.onAllNodesWithText("Открыть в OpenStreetMap").fetchSemanticsNodes().size, "a group has no single node")

        tap = StaticSignalTap(StaticSignalKind.CROSSING, 42, 1, at)
        compose.onNodeWithText("Пешеходный переход со светофором").assertIsDisplayed()
        // Never a colour or a number of seconds on the card (only that they are not known).
        listOf("красный", "зелёный", "жёлтый").forEach {
            assertEquals(0, compose.onAllNodesWithText(it, substring = true).fetchSemanticsNodes().size, it)
        }
        val texts = compose.onAllNodesWithText("", substring = true).fetchSemanticsNodes()
            .flatMap { node -> node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } }
        assertTrue(texts.none { Regex("""\d+\s*сек""").containsMatchIn(it) }, "$texts")
        assertTrue(texts.any { it.contains("секунды неизвестны") })
    }

    @Test
    fun tapsFindLightsByTheirFeatureIds() {
        val at = GeoPoint(37.5, 127.0)
        val vehicle = StaticSignal("osm:N123", at, StaticSignalKind.VEHICLE)
        val crossing = StaticSignal("osm:N456", at, StaticSignalKind.CROSSING)
        assertEquals(StaticSignalTap(StaticSignalKind.VEHICLE, 123, 1, at), StaticSignalFeature.parse(StaticSignalFeature.idOf(vehicle), at))
        assertEquals(StaticSignalTap(StaticSignalKind.CROSSING, 456, 1, at), StaticSignalFeature.parse(StaticSignalFeature.idOf(crossing), at))
        assertEquals(
            StaticSignalTap(StaticSignalKind.VEHICLE, null, 4, at),
            StaticSignalFeature.parse(StaticSignalFeature.clusterIdOf(StaticSignalKind.VEHICLE, 4), at),
        )
        listOf(null, "res:1", "fav:2", "osm-light:unknown:osm:N1", "osm-light:vehicle-cluster:0", "osm-light:vehicle-cluster:x").forEach {
            assertNull(StaticSignalFeature.parse(it, at), "$it")
        }
        assertEquals("https://www.openstreetmap.org/node/123", StaticSignalFeature.osmUrl(123))
    }

    @Test
    fun talkBackAndDiagnosticsInWords() {
        val center = GeoPoint(37.5650, 126.9850)
        val texts = mutableListOf<String>()
        compose.setContent {
            val resources = LocalResources.current
            texts += staticSignalDescription(resources, StaticSignal("osm:N1", center, StaticSignalKind.CROSSING), center, UnitSystem.METRIC)
            texts += serverAttemptText(resources, ServerAttempt("overpass-api.de", ServerResult.Busy, 900))
            texts += serverAttemptText(resources, ServerAttempt("z.overpass-api.de", ServerResult.Answered(45), 1_234))
            texts += serverAttemptText(resources, ServerAttempt("example.org", ServerResult.NotOverpass, 80))
            texts += serverAttemptText(resources, ServerAttempt("lz4.overpass-api.de", ServerResult.HttpError(502), 80))
        }
        compose.waitForIdle()
        assertEquals(
            listOf(
                "Пешеходный переход со светофором по данным OpenStreetMap, сигнал неизвестен, в центре карты",
                "overpass-api.de: перегружен",
                "z.overpass-api.de: ответил за 1234 мс (45)",
                "example.org: ответ не от Overpass — проверьте адрес в «Поставщиках данных»",
                "lz4.overpass-api.de: ошибка HTTP 502",
            ),
            texts.take(5),
        )
    }
}
