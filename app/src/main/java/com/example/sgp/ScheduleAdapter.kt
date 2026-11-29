package com.example.sgp

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

class ScheduleAdapter(
    private var theme: ScheduleTheme,
    private val onPrimary: (ScheduleListItem.Session) -> Unit,
    private val onCalendar: (ScheduleListItem.Session) -> Unit,
    private val onCardClick: (ScheduleListItem.Session) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<ScheduleListItem> = emptyList()

    fun submit(newItems: List<ScheduleListItem>, newTheme: ScheduleTheme = theme) {
        items = newItems
        theme = newTheme
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int) =
        if (items[position] is ScheduleListItem.Header) TYPE_HEADER else TYPE_SESSION

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderVH(inflater.inflate(R.layout.item_schedule_header, parent, false) as TextView)
        } else {
            SessionVH(inflater.inflate(R.layout.item_schedule_session, parent, false) as MaterialCardView)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is ScheduleListItem.Header -> (holder as HeaderVH).bind(item)
            is ScheduleListItem.Session -> (holder as SessionVH).bind(item)
        }
    }

    inner class HeaderVH(private val tv: TextView) : RecyclerView.ViewHolder(tv) {
        fun bind(item: ScheduleListItem.Header) {
            tv.text = item.title
            tv.setTextColor(theme.textSecondary)
        }
    }

    inner class SessionVH(private val card: MaterialCardView) : RecyclerView.ViewHolder(card) {
        private val tvTime: TextView = card.findViewById(R.id.tvSessionTime)
        private val tvPartner: TextView = card.findViewById(R.id.tvSessionPartner)
        private val tvSkills: TextView = card.findViewById(R.id.tvSessionSkills)
        private val tvLocation: TextView = card.findViewById(R.id.tvSessionLocation)
        private val btn: MaterialButton = card.findViewById(R.id.btnSessionAction)
        private val btnCal: MaterialButton = card.findViewById(R.id.btnAddToCalendar)

        fun bind(item: ScheduleListItem.Session) {
            card.setCardBackgroundColor(theme.cardBg)
            card.strokeColor = theme.cardStroke

            tvTime.text = item.timeLabel
            tvTime.setTextColor(theme.textSecondary)
            tvPartner.text = item.partnerName
            tvPartner.setTextColor(theme.textPrimary)
            tvSkills.text = item.skills
            tvSkills.setTextColor(theme.textSecondary)

            val target = item.meetingTarget
            val kind = ScheduleUtils.targetKind(target)

            if (kind == ScheduleUtils.TargetKind.NONE) {
                tvLocation.visibility = View.GONE
            } else {
                tvLocation.visibility = View.VISIBLE
                tvLocation.text = (if (kind == ScheduleUtils.TargetKind.LINK) "🔗 " else "📍 ") + target
                tvLocation.setTextColor(theme.textSecondary)
            }

            btn.text = when (kind) {
                ScheduleUtils.TargetKind.LINK -> "Join"
                ScheduleUtils.TargetKind.ADDRESS -> "Open in Maps"
                ScheduleUtils.TargetKind.NONE -> "View Details"
            }
            btn.backgroundTintList = ColorStateList.valueOf(theme.btnBg)
            btn.setTextColor(theme.btnText)
            btn.setOnClickListener { onPrimary(item) }

            btnCal.strokeColor = ColorStateList.valueOf(theme.cardStroke)
            btnCal.setTextColor(theme.textPrimary)
            btnCal.iconTint = ColorStateList.valueOf(theme.textPrimary)
            btnCal.setOnClickListener { onCalendar(item) }

            card.setOnClickListener { onCardClick(item) }
        }
    }

    private companion object {
        const val TYPE_HEADER = 0
        const val TYPE_SESSION = 1
    }
}