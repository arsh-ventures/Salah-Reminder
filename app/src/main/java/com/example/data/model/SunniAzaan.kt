package com.example.data.model

import androidx.annotation.RawRes
import com.example.R

data class SunniAzaan(
    val title: String,
    @RawRes val rawResId: Int,
    val origin: String
)

object SunniAzaanList {
    // Complete 17 Sunni Adhan MP3 recordings from https://praytimes.org/docs/adhan (https://praytimes.org/audio/sunni/)
    // All are bundled in res/raw/, so they play without internet.
    val azaans: List<SunniAzaan> = listOf(
        SunniAzaan(
            title = "Adhan Makkah",
            rawResId = R.raw.adhan_makkah,
            origin = "Masjid al-Haram, Makkah • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Adhan Madinah",
            rawResId = R.raw.adhan_madinah,
            origin = "Al-Masjid an-Nabawi, Madinah • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Adhan Al-Aqsa",
            rawResId = R.raw.adhan_alaqsa,
            origin = "Al-Aqsa Mosque, Jerusalem • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Abdul-Basit",
            rawResId = R.raw.abdul_basit,
            origin = "Shaykh Abdul-Basit Abdus-Samad • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Abdul-Ghaffar",
            rawResId = R.raw.abdul_ghaffar,
            origin = "Shaykh Abdul-Ghaffar • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Abdul-Hakam",
            rawResId = R.raw.abdul_hakam,
            origin = "Shaykh Abdul-Hakam • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Adhan Egypt",
            rawResId = R.raw.adhan_egypt,
            origin = "Cairo, Egypt • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Adhan Halab",
            rawResId = R.raw.adhan_halab,
            origin = "Aleppo (Halab), Syria • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Al-Hussaini",
            rawResId = R.raw.al_hussaini,
            origin = "Shaykh Al-Hussaini • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Bakir-Bash",
            rawResId = R.raw.bakir_bash,
            origin = "Shaykh Bakir-Bash • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Hafez",
            rawResId = R.raw.hafez,
            origin = "Shaykh Hafez • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Hafiz-Murad",
            rawResId = R.raw.hafiz_murad,
            origin = "Shaykh Hafiz-Murad • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Minshawi",
            rawResId = R.raw.minshawi,
            origin = "Shaykh Muhammad Siddiq Al-Minshawi • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Naghshbandi",
            rawResId = R.raw.naghshbandi,
            origin = "Shaykh Sayyid Naqshbandi • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Saber",
            rawResId = R.raw.saber,
            origin = "Shaykh Ahmad Saber • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Sharif-Doman",
            rawResId = R.raw.sharif_doman,
            origin = "Shaykh Sharif-Doman • Sunni (PrayTimes.org)"
        ),
        SunniAzaan(
            title = "Yusuf-Islam",
            rawResId = R.raw.yusuf_islam,
            origin = "Yusuf Islam • Sunni (PrayTimes.org)"
        )
    )

    fun findByTitle(title: String): SunniAzaan {
        return azaans.firstOrNull {
            it.title.equals(title, ignoreCase = true) ||
                title.contains(it.title.removePrefix("Adhan ").trim(), ignoreCase = true)
        } ?: azaans.first()
    }
}
