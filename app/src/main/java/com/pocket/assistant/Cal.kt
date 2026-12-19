package com.pocket.assistant

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.provider.CalendarContract
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Your phone's calendar: read, add and move events (needs calendar permission). */
object Cal {
    class Ev(val id: Long, val title: String, val start: Long, val end: Long, val allDay: Boolean, val location: String)

    fun canRead(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    fun canWrite(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun events(ctx: Context, from: Long, to: Long): List<Ev> {
        if (!canRead(ctx)) return emptyList()
        val out = ArrayList<Ev>()
        try {
            val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(b, from); ContentUris.appendId(b, to)
            val cols = arrayOf(
                CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION
            )
            ctx.contentResolver.query(b.build(), cols, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext() && out.size < 80) {
                    out.add(Ev(c.getLong(0), c.getString(1) ?: "(no title)", c.getLong(2), c.getLong(3), c.getInt(4) == 1, c.getString(5) ?: ""))
                }
            }
        } catch (e: Exception) { }
        return out
    }

    fun dayRange(offsetDays: Int, days: Int = 1): Pair<Long, Long> {
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, offsetDays)
        }
        val s = c.timeInMillis; c.add(Calendar.DAY_OF_YEAR, days)
        return s to c.timeInMillis
    }

    fun describe(evs: List<Ev>): String {
        if (evs.isEmpty()) return "(no events)"
        val day = SimpleDateFormat("EEE d MMM", Locale.ENGLISH)
        val t = SimpleDateFormat("h:mm a", Locale.ENGLISH)
        return evs.joinToString("\n") { e ->
            val time = if (e.allDay) "all day" else "${t.format(Date(e.start))}–${t.format(Date(e.end))}"
            "- id ${e.id}: ${day.format(Date(e.start))} $time · ${e.title}" + if (e.location.isNotBlank()) " @ ${e.location}" else ""
        }
    }

    private fun writableCalendar(ctx: Context): Long? {
        val cols = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY)
        val where = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR} AND ${CalendarContract.Calendars.VISIBLE} = 1"
        return try {
            ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, cols, where, null, null)?.use { c ->
                var first: Long? = null
                while (c.moveToNext()) {
                    if (first == null) first = c.getLong(0)
                    if (c.getInt(1) == 1) return c.getLong(0)
                }
                first
            }
        } catch (e: Exception) { null }
    }

    /** Adds an event straight to the calendar. Returns null if that isn't possible. */
    fun add(ctx: Context, title: String, start: Long, end: Long, location: String, notes: String, allDay: Boolean): Long? {
        if (!canWrite(ctx)) return null
        val cal = writableCalendar(ctx) ?: return null
        val v = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, cal)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DTSTART, start)
            put(CalendarContract.Events.DTEND, if (end > start) end else start + 3_600_000)
            put(CalendarContract.Events.EVENT_LOCATION, location)
            put(CalendarContract.Events.DESCRIPTION, notes)
            put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
            put(CalendarContract.Events.EVENT_TIMEZONE, if (allDay) "UTC" else TimeZone.getDefault().id)
        }
        return try { ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v)?.lastPathSegment?.toLongOrNull() } catch (e: Exception) { null }
    }

    fun move(ctx: Context, id: Long, start: Long, end: Long): Boolean {
        if (!canWrite(ctx)) return false
        val v = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, start)
            put(CalendarContract.Events.DTEND, if (end > start) end else start + 3_600_000)
        }
        return try { ctx.contentResolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), v, null, null) > 0 } catch (e: Exception) { false }
    }
}

/** Approximate location, for local weather and "near me". */
object Loc {
    fun has(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun last(ctx: Context): Location? {
        if (!has(ctx)) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        var best: Location? = null
        for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)) {
            try {
                val l = lm.getLastKnownLocation(p) ?: continue
                if (best == null || l.time > best.time) best = l
            } catch (e: Exception) { }
        }
        return best
    }

    /** Updates the remembered city name (call from a background thread). */
    fun refreshCity(ctx: Context): String {
        val l = last(ctx) ?: return Data.city(ctx)
        return try {
            @Suppress("DEPRECATION")
            val a = Geocoder(ctx, Locale.ENGLISH).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull()
            val name = listOfNotNull(a?.locality ?: a?.subAdminArea, a?.adminArea).joinToString(", ")
            if (name.isNotBlank()) Data.setCity(ctx, name)
            name.ifBlank { Data.city(ctx) }
        } catch (e: Exception) { Data.city(ctx) }
    }
}
