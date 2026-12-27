package com.novadial.phone.helpers

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import org.fossify.commons.extensions.getMyContactsCursor
import org.fossify.commons.extensions.notificationManager
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.MyContactsContentProvider
import com.novadial.phone.R
import com.novadial.phone.activities.MainActivity
import com.novadial.phone.extensions.clearMissedCalls
import com.novadial.phone.extensions.getNameToDisplay
import com.novadial.phone.receivers.MissedCallActionReceiver

object MissedCallNotifier {
    private const val MISSED_CALL_NOTIFICATION_ID = 50
    private const val MISSED_CALL_CHANNEL_ID = "novadial_missed_call_channel"

    /**
     * Handles Telecom's missed-call report. The count comes from the call log, after marking calls
     * the user has already dealt with (see [MissedCallReconciler]), not from Telecom, which also
     * counts those again after a reboot.
     */
    // telecomCount < 0: not a report from Telecom, only a re-check of the notification showing.
    fun refresh(context: Context, telecomCount: Int, telecomNumber: String?, onComplete: (() -> Unit)? = null) {
        ensureBackgroundThread {
            val result = MissedCallReconciler.reconcile(context)
            val unseen = result?.unseen
            when {
                // A re-check (no report from Telecom) changes nothing if the call log is unreadable.
                result == null && telecomCount < 0 -> onComplete?.invoke()

                // Call log unreadable, or Telecom reported before the call was logged: trust Telecom.
                result == null || (unseen!!.isEmpty() && result.marked == 0 && telecomCount > 0) ->
                    if (telecomCount > 0) {
                        showMissedCallNotification(context, telecomCount, telecomNumber, onComplete)
                    } else {
                        cancelMissedCallNotification(context)
                        onComplete?.invoke()
                    }

                unseen.isEmpty() -> {
                    // Everything was dealt with: also reset Telecom's count, so it stops re-reporting.
                    context.clearMissedCalls()
                    onComplete?.invoke()
                }

                else -> {
                    val first = unseen.first().number
                    val sameCaller = unseen.all { MissedCallReconciler.numbersMatch(it.number, first) }
                    showMissedCallNotification(context, unseen.size, if (sameCaller) first else null, onComplete)
                }
            }
        }
    }

    /** Re-checks a missed-call notification that is showing, e.g. after the user called back. */
    fun refreshIfShowing(context: Context) {
        val showing = try {
            context.notificationManager.activeNotifications.any { it.id == MISSED_CALL_NOTIFICATION_ID }
        } catch (ignored: SecurityException) {
            false
        }
        if (showing) refresh(context, -1, null)
    }

    fun showMissedCallNotification(context: Context, count: Int, number: String?, onComplete: (() -> Unit)? = null) {
        getContactName(context, number) { name ->
            val notificationManager = context.notificationManager
            createNotificationChannel(context, notificationManager)

            // Content intent: open Recents (Call History) tab, in the running MainActivity if there is one
            val contentIntent = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                type = "vnd.android.cursor.dir/calls"
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val contentPendingIntent = PendingIntent.getActivity(
                context,
                0,
                contentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Title: the caller. Calls from several people: "N missed calls" over "Missed".
            val severalCallers = number.isNullOrEmpty() && count > 1
            val title = if (severalCallers) context.getString(R.string.missed_calls, count) else name

            // Text: "Missed call" or "N missed calls"
            val text = if (severalCallers) {
                context.getString(R.string.missed)
            } else if (count <= 1) {
                context.getString(R.string.missed_call)
            } else {
                context.getString(R.string.missed_calls, count)
            }

            val dismissIntent = Intent(context, MissedCallActionReceiver::class.java).apply {
                action = MissedCallActionReceiver.ACTION_DISMISS
            }
            val dismissPendingIntent = PendingIntent.getBroadcast(
                context,
                3,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = NotificationCompat.Builder(context, MISSED_CALL_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_call_missed_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(contentPendingIntent)
                .setDeleteIntent(dismissPendingIntent)
                .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

            // Add actions if number is available
            if (!number.isNullOrEmpty()) {
                // Call back action
                val callBackIntent = Intent(context, MissedCallActionReceiver::class.java).apply {
                    action = MissedCallActionReceiver.ACTION_CALL_BACK
                    putExtra(MissedCallActionReceiver.EXTRA_PHONE_NUMBER, number)
                }
                val callBackPendingIntent = PendingIntent.getBroadcast(
                    context,
                    1,
                    callBackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(
                    R.drawable.ic_phone_vector,
                    context.getString(R.string.call_back),
                    callBackPendingIntent
                )

                // Message action
                val messageIntent = Intent(context, MissedCallActionReceiver::class.java).apply {
                    action = MissedCallActionReceiver.ACTION_MESSAGE
                    putExtra(MissedCallActionReceiver.EXTRA_PHONE_NUMBER, number)
                }
                val messagePendingIntent = PendingIntent.getBroadcast(
                    context,
                    2,
                    messageIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(
                    R.drawable.ic_sms_vector,
                    context.getString(R.string.message),
                    messagePendingIntent
                )
            }

            notificationManager.notify(MISSED_CALL_NOTIFICATION_ID, builder.build())
            onComplete?.invoke()
        }
    }

    fun cancelMissedCallNotification(context: Context) {
        context.notificationManager.cancel(MISSED_CALL_NOTIFICATION_ID)
    }

    private fun createNotificationChannel(context: Context, notificationManager: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = context.getString(R.string.missed) // "Missed" or we can use custom channel name
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(MISSED_CALL_CHANNEL_ID, name, importance).apply {
                enableLights(true)
                lightColor = android.graphics.Color.RED
                enableVibration(true)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun getContactName(context: Context, number: String?, callback: (String) -> Unit) {
        if (number.isNullOrEmpty()) {
            callback(context.getString(R.string.unknown))
            return
        }

        ContactsCache.getContacts(context) { contacts ->
            val privateCursor = context.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true)
            ensureBackgroundThread {
                try {
                    val privateContacts = MyContactsContentProvider.getContacts(context, privateCursor)
                    if (privateContacts.isNotEmpty()) {
                        contacts.addAll(privateContacts)
                    }
                } catch (ignored: Exception) {
                }

                val contact = contacts.firstOrNull { it.doesHavePhoneNumber(number) }
                val name = contact?.getNameToDisplay(context) ?: number
                callback(name)
            }
        }
    }
}
