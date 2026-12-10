package com.novadial.phone.helpers

import android.content.ContentValues
import android.content.Context
import android.database.SQLException
import android.provider.CallLog.Calls

/**
 * Telecom keeps a missed call "new" until the default dialer tells it the user has seen it, and
 * after every reboot it reports all calls that are still new. Calls the user dealt with some other
 * way (calling back from a contact or Favorites, answering the next call from the same person, or
 * the notification vanishing when the app was updated) were never marked, so they came back as
 * phantom missed calls after a reboot.
 *
 * A missed call followed by an answered or outgoing call with the same number has been dealt with.
 * [reconcile] marks those as read and returns the missed calls that are still unseen.
 */
object MissedCallReconciler {

    data class Entry(val id: Long, val number: String, val date: Long)

    /** [unseen]: missed calls still new, newest first; [marked]: how many were just marked read. */
    data class Result(val unseen: List<Entry>, val marked: Int)

    private const val COMPARABLE_LENGTH = 9

    private val UNSEEN_MISSED = "${Calls.TYPE} = ${Calls.MISSED_TYPE} AND ${Calls.NEW} = 1 AND " +
        "(${Calls.IS_READ} = 0 OR ${Calls.IS_READ} IS NULL)"

    private val HANDLED_TYPES = listOf(
        Calls.INCOMING_TYPE,
        Calls.OUTGOING_TYPE,
        Calls.ANSWERED_EXTERNALLY_TYPE
    )

    /** Ids of [missed] calls that have a later entry in [connected] with a matching number. */
    fun handledIds(missed: List<Entry>, connected: List<Entry>): Set<Long> =
        missed.filter { m ->
            connected.any { c -> c.date > m.date && numbersMatch(m.number, c.number) }
        }.mapTo(HashSet()) { it.id }

    /** Compares the last digits, so "+1 555-010-0199" matches "5550100199". */
    fun numbersMatch(a: String, b: String): Boolean {
        val da = a.filter { it.isDigit() }
        val db = b.filter { it.isDigit() }
        if (da.isEmpty() || db.isEmpty()) return false
        return da.takeLast(COMPARABLE_LENGTH) == db.takeLast(COMPARABLE_LENGTH)
    }

    /**
     * Marks dealt-with missed calls as read. Returns null if the call log could not be read (the
     * caller then keeps Telecom's own count).
     */
    fun reconcile(context: Context): Result? = try {
        val missed = query(
            context,
            UNSEEN_MISSED,
            null
        )
        val handled = if (missed.isEmpty()) emptySet() else handledIds(missed, connectedSince(context, missed))
        markRead(context, handled)
        Result(missed.filterNot { it.id in handled }, handled.size)
    } catch (ignored: SecurityException) {
        null
    } catch (ignored: IllegalArgumentException) {
        null
    } catch (ignored: SQLException) {
        null
    }

    /** Marks every new missed call as read, as Telecom expects the default dialer to. */
    fun markAllRead(context: Context) {
        try {
            val values = ContentValues().apply {
                put(Calls.NEW, 0)
                put(Calls.IS_READ, 1)
            }
            context.contentResolver.update(Calls.CONTENT_URI, values, UNSEEN_MISSED, null)
        } catch (ignored: SecurityException) {
        } catch (ignored: IllegalArgumentException) {
        } catch (ignored: SQLException) {
        }
    }

    private fun connectedSince(context: Context, missed: List<Entry>): List<Entry> = query(
        context,
        "${Calls.TYPE} IN (${HANDLED_TYPES.joinToString()}) AND ${Calls.DATE} > ?",
        arrayOf(missed.minOf { it.date }.toString())
    )

    private fun markRead(context: Context, ids: Set<Long>) {
        if (ids.isEmpty()) return
        val values = ContentValues().apply {
            put(Calls.NEW, 0)
            put(Calls.IS_READ, 1)
        }
        context.contentResolver.update(Calls.CONTENT_URI, values, "${Calls._ID} IN (${ids.joinToString()})", null)
    }

    private fun query(context: Context, selection: String, args: Array<String>?): List<Entry> {
        val entries = ArrayList<Entry>()
        context.contentResolver.query(
            Calls.CONTENT_URI,
            arrayOf(Calls._ID, Calls.NUMBER, Calls.DATE),
            selection,
            args,
            "${Calls.DATE} DESC"
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                entries.add(Entry(cursor.getLong(0), cursor.getString(1) ?: "", cursor.getLong(2)))
            }
        }
        return entries
    }
}
