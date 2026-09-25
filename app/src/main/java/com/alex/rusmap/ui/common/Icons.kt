package com.alex.rusmap.ui.common

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnSharpLeft
import androidx.compose.material.icons.filled.TurnSharpRight
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.Attractions
import androidx.compose.material.icons.filled.DirectionsBoat
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DirectionsSubway
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.LocalPharmacy
import androidx.compose.material.icons.filled.Luggage
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.RoundaboutRight
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.Tram
import androidx.compose.material.icons.filled.TripOrigin
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.Work
import androidx.compose.material.icons.filled.ForkRight
import androidx.compose.ui.graphics.vector.ImageVector
import com.alex.rusmap.core.domain.model.GroupIcon
import com.alex.rusmap.core.domain.model.ManeuverModifier
import com.alex.rusmap.core.domain.model.ManeuverType
import com.alex.rusmap.core.domain.model.PoiCategory
import com.alex.rusmap.core.domain.model.TransitVehicle
import com.alex.rusmap.core.domain.model.TravelMode

fun PoiCategory.icon(): ImageVector = when (this) {
    PoiCategory.FOOD -> Icons.Filled.Restaurant
    PoiCategory.CAFE -> Icons.Filled.LocalCafe
    PoiCategory.HOSPITAL -> Icons.Filled.LocalHospital
    PoiCategory.PHARMACY -> Icons.Filled.LocalPharmacy
    PoiCategory.FUEL -> Icons.Filled.LocalGasStation
    PoiCategory.PARKING -> Icons.Filled.LocalParking
    PoiCategory.TRANSIT -> Icons.Filled.Train
    PoiCategory.SHOPPING -> Icons.Filled.ShoppingBag
    PoiCategory.ACCOMMODATION -> Icons.Filled.Hotel
    PoiCategory.ATTRACTION -> Icons.Filled.Attractions
}

fun GroupIcon.icon(): ImageVector = when (this) {
    GroupIcon.STAR -> Icons.Filled.Star
    GroupIcon.HEART -> Icons.Filled.Favorite
    GroupIcon.FLAG -> Icons.Filled.Flag
    GroupIcon.FOOD -> Icons.Filled.Restaurant
    GroupIcon.CAFE -> Icons.Filled.LocalCafe
    GroupIcon.SHOP -> Icons.Filled.ShoppingBag
    GroupIcon.TRAVEL -> Icons.Filled.Luggage
    GroupIcon.WORK -> Icons.Filled.Work
    GroupIcon.HOME -> Icons.Filled.Home
    GroupIcon.PIN -> Icons.Filled.Place
}

fun TravelMode.icon(): ImageVector = when (this) {
    TravelMode.CAR -> Icons.Filled.DirectionsCar
    TravelMode.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
    TravelMode.BIKE -> Icons.AutoMirrored.Filled.DirectionsBike
    TravelMode.TRANSIT -> Icons.Filled.DirectionsBus
}

fun TransitVehicle.icon(): ImageVector = when (this) {
    TransitVehicle.SUBWAY -> Icons.Filled.DirectionsSubway
    TransitVehicle.BUS -> Icons.Filled.DirectionsBus
    TransitVehicle.TRAIN -> Icons.Filled.Train
    TransitVehicle.TRAM -> Icons.Filled.Tram
    TransitVehicle.FERRY -> Icons.Filled.DirectionsBoat
    TransitVehicle.WALK -> Icons.AutoMirrored.Filled.DirectionsWalk
}

fun maneuverIcon(type: ManeuverType, modifier: ManeuverModifier?): ImageVector = when (type) {
    ManeuverType.DEPART -> Icons.Filled.TripOrigin
    ManeuverType.ARRIVE -> Icons.Filled.SportsScore
    ManeuverType.ROUNDABOUT, ManeuverType.ROTARY, ManeuverType.ROUNDABOUT_TURN,
    ManeuverType.EXIT_ROUNDABOUT, ManeuverType.EXIT_ROTARY -> Icons.Filled.RoundaboutRight
    ManeuverType.MERGE -> Icons.AutoMirrored.Filled.MergeType
    ManeuverType.FORK -> Icons.Filled.ForkRight
    else -> when (modifier) {
        ManeuverModifier.LEFT -> Icons.Filled.TurnLeft
        ManeuverModifier.SHARP_LEFT -> Icons.Filled.TurnSharpLeft
        ManeuverModifier.RIGHT -> Icons.Filled.TurnRight
        ManeuverModifier.SHARP_RIGHT -> Icons.Filled.TurnSharpRight
        ManeuverModifier.SLIGHT_LEFT -> Icons.Filled.TurnSlightLeft
        ManeuverModifier.SLIGHT_RIGHT -> Icons.Filled.TurnSlightRight
        ManeuverModifier.UTURN -> Icons.Filled.UTurnLeft
        else -> Icons.Filled.Straight
    }
}
