package com.novadial.phone.helpers

/**
 * A contact detail as stored in ContactsContract (an email, nickname, address or note).
 * [dataIds] are the data rows holding this value: a contact merged from several accounts
 * (Google and a CardDAV address book, say) can have the same email in each, and an edit
 * must change all of them. Empty for a value the user is adding.
 */
data class DetailRow(
    val dataIds: List<Long>,
    val value: String,
    val type: Int = 0,
    val label: String = ""
)

/**
 * Works out the smallest change from what a contact has to what the editor shows, so a save
 * keeps every value, type and label the user did not touch. Saving used to delete all rows of
 * a kind and insert the typed text with a fixed type, so editing one email lost the others.
 */
object DetailEdits {

    sealed class Op {
        data class Update(val dataIds: List<Long>, val value: String, val type: Int, val label: String) : Op()
        data class Delete(val dataIds: List<Long>) : Op()
        data class Insert(val value: String, val type: Int, val label: String) : Op()
    }

    /** Rows with the same value (case and surrounding space ignored) become one [DetailRow]. */
    fun group(rows: List<Pair<Long, DetailRow>>): List<DetailRow> {
        val grouped = LinkedHashMap<String, DetailRow>()
        for ((id, row) in rows) {
            val value = row.value.trim()
            if (value.isEmpty()) continue
            val key = value.lowercase()
            val known = grouped[key]
            grouped[key] = known?.copy(dataIds = known.dataIds + id) ?: row.copy(dataIds = listOf(id), value = value)
        }
        return grouped.values.toList()
    }

    /** Changes for a list such as emails. [edited] keeps the dataIds of the rows it came from. */
    fun planList(existing: List<DetailRow>, edited: List<DetailRow>): List<Op> {
        val ops = ArrayList<Op>()
        val keptIds = edited.flatMap { it.dataIds }.toSet()
        existing.filter { row -> row.dataIds.none { it in keptIds } }
            .forEach { ops.add(Op.Delete(it.dataIds)) }
        for (row in edited) {
            val value = row.value.trim()
            val before = existing.firstOrNull { e -> e.dataIds.any { it in row.dataIds } }
            when {
                before == null -> if (value.isNotEmpty()) ops.add(Op.Insert(value, row.type, row.label))
                value.isEmpty() -> ops.add(Op.Delete(before.dataIds))
                value != before.value || row.type != before.type || row.label != before.label ->
                    ops.add(Op.Update(before.dataIds, value, row.type, row.label))
            }
        }
        return ops
    }

    /** Changes for a single field such as the nickname; an update keeps the type and label. */
    fun planSingle(existing: DetailRow?, newValue: String, newType: Int): Op? {
        val value = newValue.trim()
        return when {
            existing == null -> if (value.isNotEmpty()) Op.Insert(value, newType, "") else null
            value.isEmpty() -> Op.Delete(existing.dataIds)
            value != existing.value -> Op.Update(existing.dataIds, value, existing.type, existing.label)
            else -> null
        }
    }
}
