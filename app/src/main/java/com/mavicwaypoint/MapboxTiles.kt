package com.mavicwaypoint

import java.net.URLEncoder

internal fun isMapboxPublicToken(token: String): Boolean =
    token.matches(Regex("""pk\.[A-Za-z0-9._-]+"""))

internal fun mapboxTileUrl(token: String, zoom: Int, x: Int, y: Int): String =
    "https://api.mapbox.com/v4/mapbox.satellite/$zoom/$x/$y.jpg?access_token=" +
        URLEncoder.encode(token, "UTF-8")
