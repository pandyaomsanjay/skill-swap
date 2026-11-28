package com.example.sgp

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TradeChatAdapter(
    private val messages: List<TradeChatMessage>,
    private val currentUserEmail: String,
    var isDarkMode: Boolean = false,
    private val onDownloadAttachment: (TradeChatMessage) -> Unit,
    private val onPlayVideo: (TradeChatMessage) -> Unit,
    private val onMessageLongClick: (TradeChatMessage) -> Unit = {}
) : RecyclerView.Adapter<TradeChatAdapter.MessageVH>() {

    private val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())

    inner class MessageVH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val layoutSystemMessage: LinearLayout = itemView.findViewById(R.id.layoutSystemMessage)
        val tvSystemMessage: TextView = itemView.findViewById(R.id.tvSystemMessage)

        val layoutUserMessage: LinearLayout = itemView.findViewById(R.id.layoutUserMessage)
        val spacerStart: View = itemView.findViewById(R.id.spacerStart)
        val spacerEnd: View = itemView.findViewById(R.id.spacerEnd)
        val cardBubble: MaterialCardView = itemView.findViewById(R.id.cardBubble)
        val tvSenderName: TextView = itemView.findViewById(R.id.tvSenderName)
        val tvMessageText: TextView = itemView.findViewById(R.id.tvMessageText)
        val tvTimestamp: TextView = itemView.findViewById(R.id.tvTimestamp)

        // Attachments
        val cardLinkAttachment: MaterialCardView = itemView.findViewById(R.id.cardLinkAttachment)
        val tvLinkPlatform: TextView = itemView.findViewById(R.id.tvLinkPlatform)
        val tvLinkUrl: TextView = itemView.findViewById(R.id.tvLinkUrl)

        val cardDocumentAttachment: MaterialCardView = itemView.findViewById(R.id.cardDocumentAttachment)
        val tvDocName: TextView = itemView.findViewById(R.id.tvDocName)
        val tvDocSize: TextView = itemView.findViewById(R.id.tvDocSize)

        val cardVideoAttachment: MaterialCardView = itemView.findViewById(R.id.cardVideoAttachment)
        val tvVideoName: TextView = itemView.findViewById(R.id.tvVideoName)
        val tvVideoSize: TextView = itemView.findViewById(R.id.tvVideoSize)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageVH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_trade_chat_message, parent, false)
        return MessageVH(v)
    }

    override fun getItemCount(): Int = messages.size

    override fun onBindViewHolder(holder: MessageVH, position: Int) {
        val msg = messages[position]

        // 1. System messages
        if (msg.messageType == TradeChatMessage.TYPE_SYSTEM) {
            holder.layoutSystemMessage.visibility = View.VISIBLE
            holder.layoutUserMessage.visibility = View.GONE
            holder.tvSystemMessage.text = msg.text
            holder.itemView.setOnLongClickListener(null)
            return
        }

        holder.layoutSystemMessage.visibility = View.GONE
        holder.layoutUserMessage.visibility = View.VISIBLE

        val isOutgoing = msg.senderId.equals(currentUserEmail, ignoreCase = true)
        val context = holder.itemView.context

        // Align bubble
        if (isOutgoing) {
            holder.spacerStart.visibility = View.VISIBLE
            holder.spacerEnd.visibility = View.GONE
            holder.tvSenderName.visibility = View.GONE

            holder.cardBubble.setCardBackgroundColor(
                if (isDarkMode) Color.parseColor("#223B4E") else Color.parseColor("#1B3C53")
            )
            holder.cardBubble.strokeColor = if (isDarkMode) Color.parseColor("#2A475C") else Color.parseColor("#1B3C53")
            holder.tvMessageText.setTextColor(Color.WHITE)
            holder.tvTimestamp.setTextColor(Color.parseColor("#C9D6DE"))
        } else {
            holder.spacerStart.visibility = View.GONE
            holder.spacerEnd.visibility = View.VISIBLE
            holder.tvSenderName.visibility = View.VISIBLE
            holder.tvSenderName.text = msg.senderName.ifBlank { msg.senderId }
            holder.tvSenderName.setTextColor(if (isDarkMode) Color.parseColor("#8FA6B8") else Color.parseColor("#456882"))

            holder.cardBubble.setCardBackgroundColor(
                if (isDarkMode) Color.parseColor("#16232E") else Color.WHITE
            )
            holder.cardBubble.strokeColor = if (isDarkMode) Color.parseColor("#2A3B48") else Color.parseColor("#D2C1B6")
            holder.tvMessageText.setTextColor(if (isDarkMode) Color.parseColor("#F5F7F8") else Color.parseColor("#1B3C53"))
            holder.tvTimestamp.setTextColor(if (isDarkMode) Color.parseColor("#8FA6B8") else Color.parseColor("#78909C"))
        }

        // Long-press to open delete options
        val longClick = View.OnLongClickListener {
            if (!msg.deleted) {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onMessageLongClick(msg)
            }
            true
        }
        holder.itemView.setOnLongClickListener(longClick)
        holder.cardBubble.setOnLongClickListener(longClick)
        holder.cardLinkAttachment.setOnLongClickListener(longClick)
        holder.cardDocumentAttachment.setOnLongClickListener(longClick)
        holder.cardVideoAttachment.setOnLongClickListener(longClick)
        holder.tvMessageText.setTypeface(null, Typeface.NORMAL)

        // Text display
        if (msg.text.isNotBlank()) {
            holder.tvMessageText.visibility = View.VISIBLE
            holder.tvMessageText.text = msg.text
        } else {
            holder.tvMessageText.visibility = View.GONE
        }

        // Timestamp
        val timeMillis = if (msg.timestamp > 0L) msg.timestamp else msg.serverTimestamp?.time ?: System.currentTimeMillis()
        holder.tvTimestamp.text = timeFormat.format(Date(timeMillis))

        // Deleted message placeholder
        if (msg.deleted) {
            holder.tvMessageText.visibility = View.VISIBLE
            holder.tvMessageText.text = "This message was deleted"
            holder.tvMessageText.setTypeface(null, Typeface.ITALIC)
            holder.cardLinkAttachment.visibility = View.GONE
            holder.cardDocumentAttachment.visibility = View.GONE
            holder.cardVideoAttachment.visibility = View.GONE
            return
        }

        // ── Link attachment ──
        if (!msg.linkUrl.isNullOrBlank()) {
            holder.cardLinkAttachment.visibility = View.VISIBLE
            holder.tvLinkPlatform.text = msg.linkPlatform ?: "Meeting Link"
            holder.tvLinkUrl.text = msg.linkUrl
            holder.cardLinkAttachment.setOnClickListener {
                openUrlInBrowser(context, msg.linkUrl)
            }
        } else {
            holder.cardLinkAttachment.visibility = View.GONE
        }

        // ── Document attachment ──
        // CRITICAL FIX: We check msg.hasFile instead of !msg.fileUrl.isNullOrBlank()
        if (msg.messageType == TradeChatMessage.TYPE_DOCUMENT && msg.hasFile) {
            holder.cardDocumentAttachment.visibility = View.VISIBLE
            holder.tvDocName.text = msg.fileName ?: "Shared Document"
            holder.tvDocSize.text = TradeChatMessage.formatFileSize(msg.fileSize)
            holder.cardDocumentAttachment.setOnClickListener {
                onDownloadAttachment(msg)
            }
        } else {
            holder.cardDocumentAttachment.visibility = View.GONE
        }

        // ── Video attachment ──
        // CRITICAL FIX: We check msg.hasFile instead of !msg.fileUrl.isNullOrBlank()
        if (msg.messageType == TradeChatMessage.TYPE_VIDEO && msg.hasFile) {
            holder.cardVideoAttachment.visibility = View.VISIBLE
            holder.tvVideoName.text = msg.fileName ?: "Learning Video / Recording"
            holder.tvVideoSize.text = TradeChatMessage.formatFileSize(msg.fileSize)
            holder.cardVideoAttachment.setOnClickListener {
                onPlayVideo(msg)
            }
        } else {
            holder.cardVideoAttachment.visibility = View.GONE
        }
    }

    private fun openUrlInBrowser(context: Context, url: String) {
        try {
            val safeUrl = if (!url.startsWith("http://") && !url.startsWith("https://")) {
                "https://$url"
            } else url
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
            context.startActivity(intent)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}