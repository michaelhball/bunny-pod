package com.migspod.ui

import android.icu.text.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import com.migspod.R
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Date formats in the word order, month names and digits of one language and region. */
private class DateFormats(val locale: Locale, val zone: TimeZone) {
    val day: DateFormat = DateFormat.getInstanceForSkeleton(DateFormat.ABBR_MONTH_DAY, locale)
    val dayAndYear: DateFormat = DateFormat.getInstanceForSkeleton(DateFormat.YEAR_ABBR_MONTH_DAY, locale)
    val fullDate: DateFormat = DateFormat.getInstanceForSkeleton(DateFormat.YEAR_MONTH_DAY, locale)
}

private var cachedFormats: DateFormats? = null

// Built again when the phone's language or time zone changes while the app is running.
@Synchronized
private fun format(ms: Long, pick: DateFormats.() -> DateFormat): String {
    val locale = Locale.getDefault()
    val zone = TimeZone.getDefault()
    val formats = cachedFormats?.takeIf { it.locale == locale && it.zone == zone }
        ?: DateFormats(locale, zone).also { cachedFormats = it }
    return formats.pick().format(Date(ms))
}

/** "Nov 10" in US English */
internal fun formatDay(ms: Long): String = format(ms) { day }

/** "Nov 10, 2026" in US English */
internal fun formatDayAndYear(ms: Long): String = format(ms) { dayAndYear }

/** "November 10, 2026" in US English */
internal fun formatFullDate(ms: Long): String = format(ms) { fullDate }

/** "1h 3m", or "48m" under an hour */
@Composable
@ReadOnlyComposable
internal fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    return if (hours > 0) {
        stringResource(R.string.duration_hours_minutes, hours, minutes)
    } else {
        stringResource(R.string.duration_minutes, minutes)
    }
}
