package com.novadial.phone.adapters

import android.view.View
import android.view.ViewGroup
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.core.text.scale
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.models.contacts.ContactSource
import com.novadial.phone.databinding.ItemFilterContactSourceBinding

private const val ACCOUNT_LABEL_ALPHA = 0.7f
private const val ACCOUNT_LABEL_SCALE = 0.85f

/**
 * @param selectedIdentifiers [ContactSource.getFullIdentifier] of the initially selected sources. Names are not enough,
 * different apps can use the same account name.
 * @param accountTypeLabels user visible names of the account types, see [ContactSource.type]
 */
class FilterContactSourcesAdapter(
    val activity: BaseSimpleActivity,
    private val contactSources: List<ContactSource>,
    selectedIdentifiers: Set<String>,
    private val accountTypeLabels: Map<String, String>
) : RecyclerView.Adapter<FilterContactSourcesAdapter.ViewHolder>() {

    private val selectedKeys = HashSet<Int>()

    init {
        contactSources.forEach { contactSource ->
            if (selectedIdentifiers.contains(contactSource.getFullIdentifier())) {
                selectedKeys.add(contactSource.hashCode())
            }
        }
    }

    private fun toggleItemSelection(select: Boolean, contactSource: ContactSource, position: Int) {
        if (select) {
            selectedKeys.add(contactSource.hashCode())
        } else {
            selectedKeys.remove(contactSource.hashCode())
        }

        notifyItemChanged(position)
    }

    fun getSelectedContactSources() = contactSources.filter { selectedKeys.contains(it.hashCode()) }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        return ViewHolder(ItemFilterContactSourceBinding.inflate(activity.layoutInflater, parent, false).root)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val contactSource = contactSources[position]
        holder.bindView(contactSource)
    }

    override fun getItemCount() = contactSources.size

    private fun getDisplayText(contactSource: ContactSource): CharSequence {
        val countText = if (contactSource.count >= 0) " (${contactSource.count})" else ""
        val displayName = "${contactSource.publicName}$countText"
        val accountLabel = accountTypeLabels[contactSource.type] ?: contactSource.type
        val isLabelRedundant = accountLabel.isEmpty() || accountLabel == contactSource.publicName
        if (contactSource.type == SMT_PRIVATE || isLabelRedundant) {
            return displayName
        }

        return buildSpannedString {
            append(displayName)
            append("\n")
            color(activity.getProperTextColor().adjustAlpha(ACCOUNT_LABEL_ALPHA)) {
                scale(ACCOUNT_LABEL_SCALE) {
                    append(accountLabel)
                }
            }
        }
    }

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        fun bindView(contactSource: ContactSource): View {
            val isSelected = selectedKeys.contains(contactSource.hashCode())
            ItemFilterContactSourceBinding.bind(itemView).apply {
                filterContactSourceCheckbox.isChecked = isSelected
                filterContactSourceCheckbox.setColors(activity.getProperTextColor(), activity.getProperPrimaryColor(), activity.getProperBackgroundColor())
                filterContactSourceCheckbox.text = getDisplayText(contactSource)
                filterContactSourceHolder.setOnClickListener { viewClicked(!isSelected, contactSource) }
            }

            return itemView
        }

        private fun viewClicked(select: Boolean, contactSource: ContactSource) {
            toggleItemSelection(select, contactSource, bindingAdapterPosition)
        }
    }
}
