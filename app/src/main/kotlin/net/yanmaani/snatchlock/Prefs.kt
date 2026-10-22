package net.yanmaani.snatchlock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.widget.RadioButton
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceViewHolder
import androidx.recyclerview.widget.RecyclerView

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

// Shared preference-fragment styling: M3 Expressive-flavored list — rounded
// card rows, no dividers, edge padding.
abstract class SnatchLockPrefsFragment : PreferenceFragmentCompat() {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setDivider(ColorDrawable(android.graphics.Color.TRANSPARENT))
        setDividerHeight(0)
        val rv = view.findViewById<RecyclerView>(androidx.preference.R.id.recycler_view)
        if (rv != null) {
            val d = resources.displayMetrics.density
            rv.clipToPadding = false
            rv.setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (24 * d).toInt())
            rv.addItemDecoration(CardItemDecoration(requireContext()))
        }
    }
}

// Draws a rounded card behind every row and adds vertical gaps between rows.
class CardItemDecoration(context: Context) : RecyclerView.ItemDecoration() {
    private val dp = context.resources.displayMetrics.density
    private val paint = Paint().apply { isAntiAlias = true }
    private val gap = 3 * dp

    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        outRect.top = gap.toInt()
        outRect.bottom = gap.toInt()
    }

    override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val r = 20 * dp
        for (i in 0 until parent.childCount) {
            val v = parent.getChildAt(i)
            // category headers are not selectable rows; leave them bare
            if (!v.isClickable) continue
            paint.color = com.google.android.material.color.MaterialColors.getColor(
                v, com.google.android.material.R.attr.colorSurfaceContainerHigh)
            c.drawRoundRect(
                v.left.toFloat(), v.top.toFloat(), v.right.toFloat(), v.bottom.toFloat(), r, r, paint)
        }
    }
}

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
