package com.example.data.repository

import android.location.Location
import com.example.data.model.MasjidItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.cos

class MasjidRepository {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(14, TimeUnit.SECONDS)
        .build()

    private val overpassEndpoints = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter"
    )

    suspend fun geocodeQuery(placeQuery: String): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        try {
            val encoded = URLEncoder.encode(placeQuery, "UTF-8")
            val url = "https://nominatim.openstreetmap.org/search?format=json&q=$encoded&limit=1"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "SalahReminder/1.0 (Android)")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val arr = JSONArray(resp.body?.string() ?: "[]")
                    if (arr.length() > 0) {
                        val obj = arr.getJSONObject(0)
                        val lat = obj.getString("lat").toDoubleOrNull()
                        val lon = obj.getString("lon").toDoubleOrNull()
                        if (lat != null && lon != null) {
                            return@withContext Pair(lat, lon)
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        null
    }

    suspend fun findNearbyMasjids(userLat: Double, userLng: Double): Result<List<MasjidItem>> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                // Run deep multi-tag Overpass + Photon + Nominatim queries concurrently for maximum local coverage
                val overpass1KmDeferred = async { queryOverpassMultiTag(userLat, userLng, 1200) }
                val photonMasjidDeferred = async { queryPhotonPoi(userLat, userLng, "masjid", 1500f) }
                val photonMosqueDeferred = async { queryPhotonPoi(userLat, userLng, "mosque", 1500f) }
                val nominatimDeferred = async { queryNominatimMasjids(userLat, userLng, 1500f) }

                val combined = mutableListOf<MasjidItem>()
                val overpass1Km = overpass1KmDeferred.await()
                val photonMasjid = photonMasjidDeferred.await()
                val photonMosque = photonMosqueDeferred.await()
                val nominatim = nominatimDeferred.await()

                if (overpass1Km != null) combined.addAll(overpass1Km)
                if (photonMasjid != null) combined.addAll(photonMasjid)
                if (photonMosque != null) combined.addAll(photonMosque)
                if (nominatim != null) combined.addAll(nominatim)

                var deduplicated = deduplicateAndSort(combined)

                // If fewer than 3 masjids found within 1.2 km, expand Overpass to 2.5 km so user still sees closest masjids
                if (deduplicated.size < 3) {
                    val expandedOverpass = queryOverpassMultiTag(userLat, userLng, 2500)
                    if (!expandedOverpass.isNullOrEmpty()) {
                        combined.addAll(expandedOverpass)
                        deduplicated = deduplicateAndSort(combined)
                    }
                }

                if (deduplicated.isNotEmpty() || overpass1Km != null || photonMasjid != null || nominatim != null) {
                    Result.success(deduplicated)
                } else {
                    Result.failure(Exception("Unable to reach map servers. Please check your internet connection."))
                }
            }
        }

    private fun deduplicateAndSort(items: List<MasjidItem>): List<MasjidItem> {
        val sorted = items.sortedBy { it.distanceMeters }
        val unique = mutableListOf<MasjidItem>()

        for (candidate in sorted) {
            val isDuplicate = unique.any { existing ->
                val dist = FloatArray(1)
                Location.distanceBetween(
                    existing.latitude,
                    existing.longitude,
                    candidate.latitude,
                    candidate.longitude,
                    dist
                )
                // Consider duplicate if within 28 meters or identical normalized name within 120 meters
                dist[0] < 28f || (dist[0] < 120f && existing.name.equals(candidate.name, ignoreCase = true))
            }
            if (!isDuplicate) {
                unique.add(candidate)
            }
        }
        return unique
    }

    private fun queryOverpassMultiTag(userLat: Double, userLng: Double, radiusMeters: Int): List<MasjidItem>? {
        // Deep multi-tag query matching:
        // 1. amenity=place_of_worship + religion=muslim
        // 2. building=mosque
        // 3. Any node/way/relation named Masjid, Mosque, Jama, Jame, Jummah, Musalla, Idgah, Eidgah, مسجد, جامع
        val query = """
            [out:json][timeout:14];
            (
              nwr["amenity"="place_of_worship"]["religion"="muslim"](around:$radiusMeters,$userLat,$userLng);
              nwr["building"="mosque"](around:$radiusMeters,$userLat,$userLng);
              nwr["name"~"Masjid|Mosque|Musalla|Musallah|Jama|Jame|Jummah|Jumma|Idgah|Eidgah|مسجد|جامع",i](around:$radiusMeters,$userLat,$userLng);
            );
            out center;
        """.trimIndent()

        for (endpoint in overpassEndpoints) {
            try {
                val formBody = FormBody.Builder()
                    .add("data", query)
                    .build()

                val request = Request.Builder()
                    .url(endpoint)
                    .post(formBody)
                    .header("User-Agent", "SalahReminder/1.0 (Android)")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val bodyStr = response.body?.string() ?: return@use
                        val json = JSONObject(bodyStr)
                        val elements = json.optJSONArray("elements") ?: return@use
                        val results = mutableListOf<MasjidItem>()

                        for (i in 0 until elements.length()) {
                            val item = elements.getJSONObject(i)
                            val lat = when {
                                item.has("lat") -> item.getDouble("lat")
                                item.has("center") -> item.getJSONObject("center").getDouble("lat")
                                else -> null
                            }
                            val lon = when {
                                item.has("lon") -> item.getDouble("lon")
                                item.has("center") -> item.getJSONObject("center").getDouble("lon")
                                else -> null
                            }

                            if (lat != null && lon != null) {
                                val tags = item.optJSONObject("tags")
                                val religion = tags?.optString("religion", "") ?: ""
                                // Exclude non-Muslim places of worship if explicitly tagged with another religion
                                if (religion.isNotBlank() && !religion.equals("muslim", ignoreCase = true) && !religion.equals("islam", ignoreCase = true)) {
                                    continue
                                }

                                val name = tags?.optString("name")?.takeIf { it.isNotBlank() }
                                    ?: tags?.optString("name:en")?.takeIf { it.isNotBlank() }
                                    ?: tags?.optString("official_name")?.takeIf { it.isNotBlank() }
                                    ?: "Local Masjid"

                                val street = tags?.optString("addr:street")
                                val houseNumber = tags?.optString("addr:housenumber")
                                val suburb = tags?.optString("addr:suburb")
                                    ?: tags?.optString("addr:neighbourhood")
                                    ?: tags?.optString("addr:district")
                                    ?: tags?.optString("addr:city")

                                val locationDesc = buildString {
                                    if (!houseNumber.isNullOrBlank()) append("$houseNumber ")
                                    if (!street.isNullOrBlank()) append(street)
                                    if (!suburb.isNullOrBlank()) {
                                        if (isNotEmpty()) append(", ")
                                        append(suburb)
                                    }
                                    if (isEmpty()) {
                                        append(String.format(Locale.US, "%.5f, %.5f", lat, lon))
                                    }
                                }

                                val distResults = FloatArray(1)
                                Location.distanceBetween(userLat, userLng, lat, lon, distResults)
                                val dist = distResults[0]

                                results.add(
                                    MasjidItem(
                                        name = name,
                                        latitude = lat,
                                        longitude = lon,
                                        distanceMeters = dist,
                                        locationDescription = locationDesc
                                    )
                                )
                            }
                        }

                        return results
                    }
                }
            } catch (_: Exception) {
                // Try next Overpass mirror
            }
        }
        return null
    }

    private fun queryPhotonPoi(
        userLat: Double,
        userLng: Double,
        keyword: String,
        maxRadiusMeters: Float
    ): List<MasjidItem>? {
        return try {
            val url = "https://photon.komoot.io/api/?q=$keyword&lat=$userLat&lon=$userLng&limit=30"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "SalahReminder/1.0 (Android)")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val root = JSONObject(resp.body?.string() ?: return null)
                val features = root.optJSONArray("features") ?: return null
                val list = mutableListOf<MasjidItem>()

                for (i in 0 until features.length()) {
                    val feat = features.getJSONObject(i)
                    val geom = feat.optJSONObject("geometry") ?: continue
                    val coords = geom.optJSONArray("coordinates") ?: continue
                    if (coords.length() < 2) continue
                    val lon = coords.optDouble(0, Double.NaN)
                    val lat = coords.optDouble(1, Double.NaN)
                    if (lat.isNaN() || lon.isNaN()) continue

                    val distResults = FloatArray(1)
                    Location.distanceBetween(userLat, userLng, lat, lon, distResults)
                    val dist = distResults[0]
                    if (dist > maxRadiusMeters) continue

                    val props = feat.optJSONObject("properties")
                    val name = props?.optString("name")?.takeIf { it.isNotBlank() } ?: "Masjid"
                    val street = props?.optString("street")?.takeIf { it.isNotBlank() }
                    val district = props?.optString("district")?.takeIf { it.isNotBlank() }
                        ?: props?.optString("locality")?.takeIf { it.isNotBlank() }
                        ?: props?.optString("city")?.takeIf { it.isNotBlank() }

                    val addr = listOfNotNull(street, district).joinToString(", ").ifBlank {
                        String.format(Locale.US, "%.5f, %.5f", lat, lon)
                    }

                    list.add(
                        MasjidItem(
                            name = name,
                            latitude = lat,
                            longitude = lon,
                            distanceMeters = dist,
                            locationDescription = addr
                        )
                    )
                }
                list
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun queryNominatimMasjids(
        userLat: Double,
        userLng: Double,
        maxRadiusMeters: Float
    ): List<MasjidItem>? {
        return try {
            val dLat = 0.015 // ~1.6km box
            val dLon = 0.015 / cos(Math.toRadians(userLat)).coerceAtLeast(0.2)
            val left = userLng - dLon
            val top = userLat + dLat
            val right = userLng + dLon
            val bottom = userLat - dLat

            val combined = mutableListOf<MasjidItem>()
            for (keyword in listOf("masjid", "mosque")) {
                val url = "https://nominatim.openstreetmap.org/search?format=json&q=$keyword&bounded=1&limit=25&viewbox=$left,$top,$right,$bottom"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "SalahReminder/1.0 (Android)")
                    .build()

                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string() ?: "[]")
                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            val lat = obj.optString("lat").toDoubleOrNull() ?: continue
                            val lon = obj.optString("lon").toDoubleOrNull() ?: continue
                            val distResults = FloatArray(1)
                            Location.distanceBetween(userLat, userLng, lat, lon, distResults)
                            if (distResults[0] > maxRadiusMeters) continue

                            val displayName = obj.optString("display_name", "Masjid")
                            val parts = displayName.split(",").map { it.trim() }
                            val name = parts.firstOrNull()?.takeIf { it.isNotBlank() } ?: "Masjid"
                            val addr = parts.drop(1).take(3).joinToString(", ").ifBlank {
                                String.format(Locale.US, "%.5f, %.5f", lat, lon)
                            }
                            combined.add(
                                MasjidItem(
                                    name = name,
                                    latitude = lat,
                                    longitude = lon,
                                    distanceMeters = distResults[0],
                                    locationDescription = addr
                                )
                            )
                        }
                    }
                }
            }
            combined
        } catch (_: Exception) {
            null
        }
    }
}
