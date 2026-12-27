package com.novadial.phone.helpers

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract.RawContacts
import androidx.test.core.app.ApplicationProvider
import com.novadial.phone.extensions.config
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.models.contacts.Contact
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ContactsCacheVisibleOnlyTest {
    private lateinit var app: Application

    private val google = contact(1, SHARED_NAME)
    private val davx = contact(2, SHARED_NAME)
    private val joined = contact(3, SHARED_NAME)
    private val local = contact(4, "")
    private val private = contact(5, SMT_PRIVATE)
    private val all = listOf(google, davx, joined, local, private)

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        app.config.wasLocalAccountInitialized = true
        Robolectric.setupContentProvider(FakeRawContactsProvider::class.java, "com.android.contacts")
    }

    private fun contact(id: Int, source: String) = Contact(id = id, contactId = id, source = source)

    private fun visibleWhenIgnoring(vararg ignored: String): List<Contact> {
        app.config.ignoredContactSources = hashSetOf(*ignored)
        return ContactsCache.visibleOnly(app, all)
    }

    @Test
    fun showsEverythingWhenNothingIsUnticked() {
        assertEquals(all, visibleWhenIgnoring())
    }

    @Test
    fun untickingOneOfTwoSameNamedAccountsHidesOnlyItsContacts() {
        assertEquals(listOf(google, joined, local, private), visibleWhenIgnoring(DAVX_ID))
        assertEquals(listOf(davx, joined, local, private), visibleWhenIgnoring(GOOGLE_ID))
    }

    @Test
    fun hidesAJoinedContactOnlyWhenAllItsAccountsAreUnticked() {
        assertEquals(listOf(local, private), visibleWhenIgnoring(GOOGLE_ID, DAVX_ID))
    }

    @Test
    fun filtersPhoneStorageAndPrivateContacts() {
        assertEquals(listOf(google, davx, joined, private), visibleWhenIgnoring(PHONE_STORAGE_ID))
        assertEquals(listOf(google, davx, joined, local), visibleWhenIgnoring(SMT_PRIVATE))
    }

    class FakeRawContactsProvider : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor {
            val columns = projection ?: arrayOf(RawContacts.CONTACT_ID, RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE)
            val cursor = MatrixCursor(columns)
            if (uri.path == RawContacts.CONTENT_URI.path) {
                ROWS.forEachIndexed { index, (contactId, name, type) ->
                    val values = mapOf(
                        RawContacts._ID to index + 1,
                        RawContacts.CONTACT_ID to contactId,
                        RawContacts.ACCOUNT_NAME to name,
                        RawContacts.ACCOUNT_TYPE to type
                    )
                    cursor.addRow(columns.map { values[it] })
                }
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
    }

    companion object {
        private const val SHARED_NAME = "me@example.com"
        private const val GOOGLE_ID = "$SHARED_NAME:com.google"
        private const val DAVX_ID = "$SHARED_NAME:bitfire.at.davdroid"
        private const val PHONE_STORAGE_ID = ":"
        private val ROWS = listOf(
            Triple(1, SHARED_NAME, "com.google"),
            Triple(2, SHARED_NAME, "bitfire.at.davdroid"),
            Triple(3, SHARED_NAME, "com.google"),
            Triple(3, SHARED_NAME, "bitfire.at.davdroid"),
            Triple(4, null, null)
        )
    }
}
