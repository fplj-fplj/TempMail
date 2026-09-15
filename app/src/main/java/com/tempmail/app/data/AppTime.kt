package com.tempmail.app.data

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Timestamp handling for Cloudflare D1 values.
 *
 * D1 `datetime('now')` produces `YYYY-MM-DD HH:MM:SS` in **UTC with no zone
 * marker**. Parsing that with a "local" assumption shifts every displayed time
 * by the device's offset (8 hours for Asia/Shanghai), which is exactly the bug
 * the reference client had to work around. Every value is therefore treated as
 * UTC unless it already carries an explicit zone.
 */
object AppTime {

    /** Typical D1 shape: `2026-01-31 12:34:56` */
    private val D1_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /** Same, with fractional seconds: `2026-01-31 12:34:56.789` */
    private val D1_FORMAT_MILLIS: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    /**
     * Parses a backend timestamp into epoch milliseconds, or `null` when the
     * value is absent/unparseable. Returning null (rather than "now") keeps
     * "unknown time" distinguishable from "just arrived".
     */
    fun parseToEpochMillis(raw: String?): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null

        // Bare `YYYY-MM-DD HH:MM:SS` (what D1 produces) has no zone marker, and
        // `Instant.parse` cannot read it, so handle it explicitly as UTC.
        if (!value.endsWith("Z") && !value.endsWith("z") && !hasExplicitOffset(value)) {
            return parseAsUtcLocal(value)
        }

        // Explicit zone (ISO-8601 with Z or +hh:mm) -> trust it.
        return runCatching { Instant.parse(normalizeForInstant(value)).toEpochMilli() }
            .getOrElse { parseAsUtcLocal(value) }
    }

    /**
     * Whether the value already carries an explicit UTC offset.
     *
     * The time portion is delimited by a space (D1's `YYYY-MM-DD HH:MM:SS`) or by
     * a `T` (ISO-8601). Only looking for a space silently treated
     * `2026-01-31T12:34:56+08:00` as UTC — an eight-hour error.
     */
    private fun hasExplicitOffset(value: String): Boolean {
        val timePart = value.substringAfterLast(' ').substringAfterLast('T')
        return OFFSET_REGEX.containsMatchIn(timePart)
    }

    /** `+08:00`, `+0800`, `+08`, optionally seconds; and a trailing `Z`. */
    private val OFFSET_REGEX = Regex("[+-]\\d{2}(?::?\\d{2})?(?::?\\d{2})?$")

    private fun normalizeForInstant(value: String): String {
        // `2026-01-31 12:34:56Z` -> `2026-01-31T12:34:56Z`
        val t = value.indexOf(' ')
        return if (t > 0 && value[t + 1].isDigit()) {
            value.substring(0, t) + "T" + value.substring(t + 1)
        } else {
            value
        }
    }

    private fun parseAsUtcLocal(value: String): Long? {
        val text = value.trim().removeSuffix("Z").removeSuffix("z")
        val parsed = runCatching { LocalDateTime.parse(text, D1_FORMAT_MILLIS) }
            .recoverCatching { LocalDateTime.parse(text, D1_FORMAT) }
            .getOrNull()
            ?: return null
        return parsed.toInstant(ZoneOffset.UTC).toEpochMilli()
    }

    /** Formats a timestamp for display in the given zone, relative when recent. */
    fun formatDisplay(raw: String?, zone: ZoneId = ZoneId.systemDefault()): String {
        val millis = parseToEpochMillis(raw) ?: return raw.orEmpty()
        val then = Instant.ofEpochMilli(millis)
        val now = Instant.now()

        val minutes = ChronoUnit.MINUTES.between(then, now)
        if (minutes in 0..0) return "刚刚"
        if (minutes in 1..59) return "$minutes 分钟前"

        val hours = ChronoUnit.HOURS.between(then, now)
        if (hours in 1..23) return "$hours 小时前"

        val days = ChronoUnit.DAYS.between(then, now)
        if (days in 1..6) return "$days 天前"

        val local = then.atZone(zone)
        val pattern = if (local.year == now.atZone(zone).year) "MM-dd HH:mm" else "yyyy-MM-dd HH:mm"
        return local.format(DateTimeFormatter.ofPattern(pattern))
    }

    /** Full timestamp for detail screens. */
    fun formatFull(raw: String?, zone: ZoneId = ZoneId.systemDefault()): String {
        val millis = parseToEpochMillis(raw) ?: return raw.orEmpty()
        return Instant.ofEpochMilli(millis)
            .atZone(zone)
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    }

    /** ISO-8601 UTC, used for locally generated values such as "created at". */
    fun nowIsoUtc(): String = DateTimeFormatter.ISO_INSTANT.format(Instant.now())
}
