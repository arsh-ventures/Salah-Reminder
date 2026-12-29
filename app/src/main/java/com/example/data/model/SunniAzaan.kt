package com.example.data.model

import androidx.annotation.RawRes
import com.example.R

data class SunniAzaan(
    val title: String,
    @RawRes val rawResId: Int,
    val primaryUrl: String,
    val origin: String = "Sunni Adhan • PrayTimes.org",
    val fallbackUrls: List<String> = emptyList()
) {
    val allUrls: List<String>
        get() = listOf(primaryUrl) + fallbackUrls

    val candidateUrls: List<String>
        get() = allUrls
}

object SunniAzaanList {
    // Complete 17 Sunni Adhan MP3 recordings from https://praytimes.org/docs/adhan (https://praytimes.org/audio/sunni/)
    // Both pre-bundled in res/raw/ for instant glitch-free playback and linked to their official PrayTimes.org URLs.
    val azaans: List<SunniAzaan> = listOf(
        SunniAzaan(
            title = "Adhan Makkah",
            rawResId = R.raw.adhan_makkah,
            origin = "Masjid al-Haram, Makkah • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Adhan-Makkah.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Adhan-Makkah.mp3")
        ),
        SunniAzaan(
            title = "Adhan Madinah",
            rawResId = R.raw.adhan_madinah,
            origin = "Al-Masjid an-Nabawi, Madinah • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Adhan-Madinah.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Adhan-Madinah.mp3")
        ),
        SunniAzaan(
            title = "Adhan Al-Aqsa",
            rawResId = R.raw.adhan_alaqsa,
            origin = "Al-Aqsa Mosque, Jerusalem • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Adhan-Alaqsa.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Adhan-Alaqsa.mp3")
        ),
        SunniAzaan(
            title = "Abdul-Basit",
            rawResId = R.raw.abdul_basit,
            origin = "Shaykh Abdul-Basit Abdus-Samad • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Abdul-Basit.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Abdul-Basit.mp3")
        ),
        SunniAzaan(
            title = "Abdul-Ghaffar",
            rawResId = R.raw.abdul_ghaffar,
            origin = "Shaykh Abdul-Ghaffar • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Abdul-Ghaffar.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Abdul-Ghaffar.mp3")
        ),
        SunniAzaan(
            title = "Abdul-Hakam",
            rawResId = R.raw.abdul_hakam,
            origin = "Shaykh Abdul-Hakam • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Abdul-Hakam.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Abdul-Hakam.mp3")
        ),
        SunniAzaan(
            title = "Adhan Egypt",
            rawResId = R.raw.adhan_egypt,
            origin = "Cairo, Egypt • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Adhan-Egypt.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Adhan-Egypt.mp3")
        ),
        SunniAzaan(
            title = "Adhan Halab",
            rawResId = R.raw.adhan_halab,
            origin = "Aleppo (Halab), Syria • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Adhan-Halab.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Adhan-Halab.mp3")
        ),
        SunniAzaan(
            title = "Al-Hussaini",
            rawResId = R.raw.al_hussaini,
            origin = "Shaykh Al-Hussaini • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Al-Hussaini.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Al-Hussaini.mp3")
        ),
        SunniAzaan(
            title = "Bakir-Bash",
            rawResId = R.raw.bakir_bash,
            origin = "Shaykh Bakir-Bash • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Bakir-Bash.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Bakir-Bash.mp3")
        ),
        SunniAzaan(
            title = "Hafez",
            rawResId = R.raw.hafez,
            origin = "Shaykh Hafez • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Hafez.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Hafez.mp3")
        ),
        SunniAzaan(
            title = "Hafiz-Murad",
            rawResId = R.raw.hafiz_murad,
            origin = "Shaykh Hafiz-Murad • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Hafiz-Murad.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Hafiz-Murad.mp3")
        ),
        SunniAzaan(
            title = "Minshawi",
            rawResId = R.raw.minshawi,
            origin = "Shaykh Muhammad Siddiq Al-Minshawi • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Minshawi.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Minshawi.mp3")
        ),
        SunniAzaan(
            title = "Naghshbandi",
            rawResId = R.raw.naghshbandi,
            origin = "Shaykh Sayyid Naqshbandi • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Naghshbandi.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Naghshbandi.mp3")
        ),
        SunniAzaan(
            title = "Saber",
            rawResId = R.raw.saber,
            origin = "Shaykh Ahmad Saber • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Saber.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Saber.mp3")
        ),
        SunniAzaan(
            title = "Sharif-Doman",
            rawResId = R.raw.sharif_doman,
            origin = "Shaykh Sharif-Doman • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Sharif-Doman.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Sharif-Doman.mp3")
        ),
        SunniAzaan(
            title = "Yusuf-Islam",
            rawResId = R.raw.yusuf_islam,
            origin = "Yusuf Islam • Sunni (PrayTimes.org)",
            primaryUrl = "https://praytimes.org/audio/sunni/Yusuf-Islam.mp3",
            fallbackUrls = listOf("http://praytimes.org/audio/sunni/Yusuf-Islam.mp3")
        )
    )

    fun findByTitle(title: String): SunniAzaan {
        return azaans.firstOrNull {
            it.title.equals(title, ignoreCase = true) ||
                title.contains(it.title.removePrefix("Adhan ").trim(), ignoreCase = true)
        } ?: azaans.first()
    }

    fun fromTitle(title: String): SunniAzaan = findByTitle(title)
}
