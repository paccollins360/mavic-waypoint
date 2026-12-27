package com.mavicwaypoint

import java.net.URLEncoder

internal fun isMapboxPublicToken(token: String): Boolean =
    token.matches(Regex("""pk\.[A-Za-z0-9._-]+"""))

internal fun mapboxTileUrl(token: String, zoom: Int, x: Int, y: Int): String =
    "https://api.mapbox.com/v4/mapbox.satellite/$zoom/$x/$y.jpg?access_token=" +
        URLEncoder.encode(token, "UTF-8")

internal fun mapboxResponseError(code: Int, contentType: String?): String? = when (code) {
    200 -> if (contentType?.startsWith("image/", ignoreCase = true) == true) null
        else "Mapbox returned a non-image response. Check your connection."
    401 -> "Mapbox rejected the token. Check it or create a new public token."
    403 -> "Mapbox denied access. Check token permissions, URL restrictions, and account limits."
    429 -> "Mapbox rate limit reached. Try again later."
    else -> "Mapbox request failed (HTTP $code). Check your connection and account."
}
