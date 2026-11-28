package com.jamesellette.trailmaster.core.database

import androidx.room.TypeConverter
import java.time.Instant

/** Enums are stored by name (Room's default); these cover the remaining non-primitive columns. */
internal class Converters {
    @TypeConverter
    fun instantToMillis(value: Instant?): Long? = value?.toEpochMilli()

    @TypeConverter
    fun millisToInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)

    // Layer IDs are simple identifiers (e.g. "usgs-topo"), so a comma-separated string is enough.
    @TypeConverter
    fun stringListToString(value: List<String>): String = value.joinToString(",")

    @TypeConverter
    fun stringToStringList(value: String): List<String> =
        if (value.isEmpty()) emptyList() else value.split(",")
}
