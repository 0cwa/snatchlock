package net.yanmaani.snatchlock

import android.content.Context
import android.widget.RadioButton
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceViewHolder

// Small preference-framework helpers shared by the screens.

// Walk every preference in a screen/category tree.
fun PreferenceGroup.forEachPref(action: (Preference) -> Unit) {
    for (i in 0 until preferenceCount) {
        val p = getPreference(i)
        action(p)
        (p as? PreferenceGroup)?.forEachPref(action)
    }
}

// Full-bleed rows (no icon gutter), like AOSP App info / Settings text rows.
fun PreferenceGroup.clearIconSpace() = forEachPref { it.isIconSpaceReserved = false }

// Radio selection row (AOSP radio-list pattern, e.g. model choice). The
// framework 1.2.1 has no radio/ring preference, so the widget state is bound
// manually. Long-press support is piggybacked here because the framework
// also lacks it; used for model deletion.
class RadioPreference(context: Context) : Preference(context) {
    var checked: Boolean = false
        set(v) { field = v; notifyChanged() }
    var onLongClick: (() -> Boolean)? = null

    init {
        widgetLayoutResource = R.layout.pref_radio
        isPersistent = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        (holder.findViewById(R.id.radio) as? RadioButton)?.isChecked = checked
        holder.itemView.setOnLongClickListener { onLongClick?.invoke() ?: false }
    }
}
