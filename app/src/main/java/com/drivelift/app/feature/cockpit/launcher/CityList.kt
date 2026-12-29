package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import java.text.Normalizer
import java.util.Locale

/** A city from the list. [region] tells two of the same name apart, and is only known in the United States. */
data class City(val name: String, val countryCode: String, val region: String, val latitude: Double, val longitude: Double) {
    val coordinates: CityCoordinates get() = CityCoordinates(name, latitude, longitude)

    /** "Karachi, Pakistan". */
    fun label(locale: Locale = Locale.getDefault()): String = listOf(
        name,
        region,
        Locale.Builder().setRegion(countryCode).build().getDisplayCountry(locale),
    ).filter { it.isNotBlank() }.joinToString(", ")
}

/**
 * Every city of 15,000 people or more, the largest first, kept in the app. So the name that is typed never
 * leaves the phone. Places and coordinates from GeoNames (geonames.org), CC BY 4.0.
 */
class CityList private constructor(private val cities: List<City>) {
    /** Each name as it is looked for: without accents and in small letters. */
    private val plain = cities.map { plain(it.name) }

    /** What begins with [typed], then what has a later word that does. The largest city comes first in both. */
    fun matches(typed: String, limit: Int = SHOWN): List<City> {
        val wanted = plain(typed)
        if (wanted.length < LEAST_LETTERS) return emptyList()
        val whole = ArrayList<City>()
        val begins = ArrayList<City>()
        val later = ArrayList<City>()
        plain.forEachIndexed { at, name ->
            when {
                name == wanted -> whole += cities[at]
                name.startsWith(wanted) -> if (begins.size < limit) begins += cities[at]
                name.contains(" $wanted") || name.contains("-$wanted") -> if (later.size < limit) later += cities[at]
            }
        }
        return (whole + begins + later).take(limit)
    }

    companion object {
        const val SHOWN = 5
        const val LEAST_LETTERS = 2
        private const val ASSET = "weather/cities.tsv"
        private val MARKS = Regex("\\p{M}+")

        /** Reads the whole list. Takes a moment, so never on the main thread. */
        fun load(context: Context): CityList =
            context.assets.open(ASSET).bufferedReader().useLines { of(it) }

        internal fun of(lines: Sequence<String>): CityList = CityList(lines.mapNotNull(::city).toList())

        private fun city(line: String): City? {
            val parts = line.split('\t')
            if (parts.size != 5) return null
            return City(parts[0], parts[1], parts[2], parts[3].toDoubleOrNull() ?: return null, parts[4].toDoubleOrNull() ?: return null)
        }

        internal fun plain(name: String): String =
            Normalizer.normalize(name.trim(), Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)
    }
}
