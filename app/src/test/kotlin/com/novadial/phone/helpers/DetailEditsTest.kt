package com.novadial.phone.helpers

import com.novadial.phone.helpers.DetailEdits.Op
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailEditsTest {

    private val home = DetailRow(listOf(1L), "me@example.com", 1, "")
    private val custom = DetailRow(listOf(2L, 7L), "work@example.org", 0, "Home1")

    @Test
    fun `saving without changes changes nothing`() {
        assertTrue(DetailEdits.planList(listOf(home, custom), listOf(home, custom)).isEmpty())
    }

    @Test
    fun `editing one email keeps the other and its custom label`() {
        val edited = listOf(home.copy(value = "new@example.com"), custom)
        assertEquals(
            listOf(Op.Update(listOf(1L), "new@example.com", 1, "")),
            DetailEdits.planList(listOf(home, custom), edited)
        )
    }

    @Test
    fun `an email in two merged accounts is updated in both`() {
        val edited = listOf(home, custom.copy(value = "work@example.net"))
        assertEquals(
            listOf(Op.Update(listOf(2L, 7L), "work@example.net", 0, "Home1")),
            DetailEdits.planList(listOf(home, custom), edited)
        )
    }

    @Test
    fun `removed or emptied emails are deleted, new ones inserted`() {
        val edited = listOf(home.copy(value = "  "), DetailRow(emptyList(), "added@example.com", 2))
        assertEquals(
            listOf(
                Op.Delete(listOf(2L, 7L)),
                Op.Delete(listOf(1L)),
                Op.Insert("added@example.com", 2, "")
            ),
            DetailEdits.planList(listOf(home, custom), edited)
        )
    }

    @Test
    fun `changing only the type updates the row`() {
        val edited = listOf(home.copy(type = 2))
        assertEquals(listOf(Op.Update(listOf(1L), home.value, 2, "")), DetailEdits.planList(listOf(home), edited))
    }

    @Test
    fun `a blank new row is ignored`() {
        assertTrue(DetailEdits.planList(emptyList(), listOf(DetailRow(emptyList(), " ", 1))).isEmpty())
    }

    @Test
    fun `single field keeps its type and label when edited`() {
        val nickname = DetailRow(listOf(4L), "Bob", 3, "Alias")
        assertEquals(Op.Update(listOf(4L), "Rob", 3, "Alias"), DetailEdits.planSingle(nickname, "Rob ", 1))
        assertNull(DetailEdits.planSingle(nickname, "Bob", 1))
        assertEquals(Op.Delete(listOf(4L)), DetailEdits.planSingle(nickname, "", 1))
        assertEquals(Op.Insert("Bob", 1, ""), DetailEdits.planSingle(null, "Bob", 1))
        assertNull(DetailEdits.planSingle(null, "", 1))
    }

    @Test
    fun `rows with the same value are grouped, ignoring case`() {
        val rows = listOf(
            1L to DetailRow(emptyList(), "Me@Example.com", 1),
            5L to DetailRow(emptyList(), "me@example.com ", 1),
            6L to DetailRow(emptyList(), "", 1)
        )
        assertEquals(listOf(DetailRow(listOf(1L, 5L), "Me@Example.com", 1)), DetailEdits.group(rows))
    }
}
