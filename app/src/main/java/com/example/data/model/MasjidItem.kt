package com.example.data.model

data class MasjidItem(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val distanceMeters: Float,
    val locationDescription: String = ""
) {
    val distanceMetersOrKmText: String
        get() = if (distanceMeters < 1000f) {
            "${distanceMeters.toInt()} m"
        } else {
            String.format(java.util.Locale.US, "%.2f km", distanceMeters / 1000f)
        }
}
