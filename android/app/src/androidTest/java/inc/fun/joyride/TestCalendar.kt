package inc.`fun`.joyride

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events

/** A calendar that belongs to no account and goes away with [close]. Only for a device without a calendar of someone, see [none]. */
internal class TestCalendar(private val context: Context, private val name: String = "Halo test") : AutoCloseable {
    private val table = Calendars.CONTENT_URI.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, "halo-test").appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()
    private val id = ContentUris.parseId(context.contentResolver.insert(table, ContentValues().apply {
        put(Calendars.ACCOUNT_NAME, "halo-test")
        put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        put(Calendars.OWNER_ACCOUNT, "halo-test")
        put(Calendars.NAME, "Halo test")
        put(Calendars.CALENDAR_DISPLAY_NAME, name)
        put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER)
        put(Calendars.VISIBLE, 1)
        put(Calendars.SYNC_EVENTS, 1)
    })!!)

    /** Someone took away the right to write in it. */
    fun lock() = check(context.contentResolver.update(ContentUris.withAppendedId(table, id), ContentValues().apply { put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_READ) }, null, null) == 1)
    fun titles(): List<String> = context.contentResolver.query(Events.CONTENT_URI, arrayOf(Events.TITLE), "${Events.CALENDAR_ID} = $id AND ${Events.DELETED} = 0", null, null)!!
        .use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0)) } }
    override fun close() { context.contentResolver.delete(ContentUris.withAppendedId(table, id), null, null) }

    companion object {
        fun none(context: Context) = context.contentResolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID), null, null, null)!!.use { it.count == 0 }
    }
}
