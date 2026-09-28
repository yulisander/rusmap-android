package com.alex.rusmap.core.data.style

/** Road classes of the OpenMapTiles `transportation` layer that a [MapPalette] colours, most important first. */
enum class RoadClass(val omtClass: String) {
    MOTORWAY("motorway"),
    TRUNK("trunk"),
    PRIMARY("primary"),
    SECONDARY("secondary"),
    TERTIARY("tertiary"),
    MINOR("minor"),
    SERVICE("service"),
    TRACK("track"),
    ;

    companion object {
        fun fromOmt(value: String): RoadClass? = entries.firstOrNull { it.omtClass == value }
    }
}

/** The inner line of a road and its casing (the darker edge drawn under it). */
data class RoadColors(val fill: String, val casing: String)

/** Text and halo colours of map labels (place names, street names, water names, points of interest). */
data class LabelColors(
    val place: String,
    val road: String,
    val water: String,
    val poi: String,
    val halo: String,
    val waterHalo: String,
)

/**
 * Administrative boundaries: countries strongest (with a halo in the land colour's opposite), regions weaker, local
 * divisions weakest; disputed and maritime country borders keep the country colour but are drawn dashed/dotted.
 */
data class BoundaryColors(val country: String, val halo: String, val region: String, val local: String)

/**
 * Colours of the RusMap look of the basemap, applied by [StylePainter] to an OpenMapTiles-schema style (OpenFreeMap):
 * each road class has its own colour (motorway red-orange → trunk orange → primary amber → secondary yellow → tertiary
 * pale yellow → streets white), buildings have their own fill and a darker outline in a hue that neither land nor
 * roads use, water and greenery stay clearly blue and green, and labels keep a readable contrast. Colours are
 * `#RRGGBB`; their differences are checked by tests (CIE76 ΔE, WCAG contrast).
 */
data class MapPalette(
    val id: String,
    val background: String,
    val residential: String,
    val water: String,
    val waterway: String,
    val park: String,
    val wood: String,
    val grass: String,
    val buildingFill: String,
    val buildingOutline: String,
    val buildingExtrusion: String,
    val roads: Map<RoadClass, RoadColors>,
    /** Tunnels are drawn in their class colour mixed this much towards [background]. */
    val tunnelFade: Double,
    val labels: LabelColors,
    val boundaries: BoundaryColors,
) {
    init {
        require(RoadClass.entries.all { it in roads }) { "every road class needs colours" }
    }

    companion object {
        /** Day: warm light land, lavender-grey buildings, roads from white streets to a red-orange motorway. */
        val DAY = MapPalette(
            id = "rusmap-day",
            background = "#EEEAE2",
            residential = "#E9E4DA",
            water = "#8FC1EC",
            waterway = "#7AB3E6",
            park = "#C5E3B4",
            wood = "#B5D9A0",
            grass = "#CBE7B9",
            buildingFill = "#D9D3E6",
            buildingOutline = "#A59DBF",
            buildingExtrusion = "#D4CDE3",
            roads = mapOf(
                RoadClass.MOTORWAY to RoadColors(fill = "#F0765A", casing = "#B34A32"),
                RoadClass.TRUNK to RoadColors(fill = "#FFA15C", casing = "#C8702F"),
                RoadClass.PRIMARY to RoadColors(fill = "#FFC766", casing = "#C98F35"),
                RoadClass.SECONDARY to RoadColors(fill = "#FFE385", casing = "#C7AC4A"),
                RoadClass.TERTIARY to RoadColors(fill = "#FFF5C4", casing = "#CFC28C"),
                RoadClass.MINOR to RoadColors(fill = "#FFFFFF", casing = "#C4BDB2"),
                RoadClass.SERVICE to RoadColors(fill = "#FFFFFF", casing = "#CFC9BF"),
                RoadClass.TRACK to RoadColors(fill = "#F7F3EC", casing = "#CFC9BF"),
            ),
            tunnelFade = 0.45,
            labels = LabelColors(
                place = "#1F2328",
                road = "#333333",
                water = "#2F5F8F",
                poi = "#505050",
                halo = "#FFFFFF",
                waterHalo = "#FFFFFF",
            ),
            boundaries = BoundaryColors(country = "#7A2E8E", halo = "#FFFFFF", region = "#A08DB5", local = "#B9ADC6"),
        )

        /** Night: dark slate land, slate-blue buildings with a light outline, muted warm roads, light labels. */
        val NIGHT = MapPalette(
            id = "rusmap-night",
            background = "#1D2227",
            residential = "#22282E",
            water = "#0F2C47",
            waterway = "#1B476E",
            park = "#1C3325",
            wood = "#1A3022",
            grass = "#1F3829",
            buildingFill = "#39415A",
            buildingOutline = "#5F6B8C",
            buildingExtrusion = "#404963",
            roads = mapOf(
                RoadClass.MOTORWAY to RoadColors(fill = "#C85A43", casing = "#5E2A1F"),
                RoadClass.TRUNK to RoadColors(fill = "#B96C35", casing = "#56341B"),
                RoadClass.PRIMARY to RoadColors(fill = "#A7823C", casing = "#4D3D1E"),
                RoadClass.SECONDARY to RoadColors(fill = "#8C7E4A", casing = "#403A24"),
                RoadClass.TERTIARY to RoadColors(fill = "#6F6B55", casing = "#34322A"),
                RoadClass.MINOR to RoadColors(fill = "#5A5E63", casing = "#2A2F36"),
                RoadClass.SERVICE to RoadColors(fill = "#51555A", casing = "#2A2F36"),
                RoadClass.TRACK to RoadColors(fill = "#4B4F54", casing = "#2A2F36"),
            ),
            tunnelFade = 0.4,
            labels = LabelColors(
                place = "#D2D6DC",
                road = "#AEB6C1",
                water = "#8DB6DE",
                poi = "#9FA7B3",
                halo = "#1D2227",
                waterHalo = "#0F2C47",
            ),
            boundaries = BoundaryColors(country = "#E596EE", halo = "#0B0E12", region = "#7C7292", local = "#5E5870"),
        )
    }
}
