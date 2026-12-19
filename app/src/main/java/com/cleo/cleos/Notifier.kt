package com.cleo.cleos

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.graphics.drawable.IconCompat
import com.cleo.cleos.data.ImageStore
import com.cleo.cleos.data.StickerText
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.LetterEntity
import com.cleo.cleos.data.db.MessageEntity

/**
 * What a TA sends on its own (ai/Later.kt), a reply it finished after the person left, and letters
 * arriving, as notifications. Tapping one opens that conversation, or that letter.
 *
 * Both channels are created at high importance from the start. Android lets an app lower a
 * channel's importance but never raise it again (only the person can, in system settings): an
 * earlier app of the same kind shipped its channel at the default level, which on some phones
 * means no banner, and changing the code afterwards did nothing for anyone who had it already.
 * Whether it rings or stays silent is then up to the phone's own settings, as with any chat.
 */
class Notifier(private val context: Context, private val images: ImageStore) {
    /** Mirrors AppSettings.islandEnabled; set from CleosApp. Promotes ongoing notifications to the island. */
    @Volatile var islandEnabled: Boolean = true

    /**
     * Whether the long-lived "正在回复" notification is promoted too. Mirrors
     * AppSettings.replyIslandEnabled; off by default so the shade keeps ordinary glass cards.
     */
    @Volatile var replyIslandEnabled: Boolean = false

    /**
     * The reply that just finished, kept briefly so ReplyKeeper can turn the "正在回你" island into
     * a "N 条新消息" done state before it goes away. Written from the app's replied callback.
     */
    private data class Finished(val name: String, val avatar: String?, val emoji: String?, val conversationId: Long, val count: Int, val at: Long)
    @Volatile private var finished: Finished? = null

    /** Called when a reply is delivered. [count] is how many messages it produced. */
    fun noteFinished(ta: CompanionEntity, conversationId: Long, count: Int) {
        if (count > 0) finished = Finished(ta.name.trim().ifEmpty { "TA" }, ta.avatar, ta.avatarEmoji, conversationId, count, System.currentTimeMillis())
    }

    /**
     * Turns the running "正在回你" chip into a short-lived "N 条新消息" state. Uses its own id so it
     * does not collide with the foreground service notification ReplyKeeper removes on stop.
     * Returns true when a fresh finished reply was shown.
     */
    fun showFinished(): Boolean {
        val f = finished ?: return false
        if (System.currentTimeMillis() - f.at > 60_000L) { finished = null; return false }
        finished = null
        if (!allowed()) return false
        val person = Person.Builder().setName(f.name).setImportant(true).apply {
            avatarBitmap(f.avatar)?.let { setIcon(IconCompat.createWithBitmap(it)) }
                ?: f.emoji?.takeIf { it.isNotBlank() }?.let { setIcon(IconCompat.createWithBitmap(emojiBitmap(it))) }
        }.build()
        val image = avatarBitmap(f.avatar) ?: f.emoji?.takeIf { it.isNotBlank() }?.let { emojiBitmap(it) }
        val notification = NotificationCompat.Builder(context, CHANNEL_WORKING)
            .setSmallIcon(R.drawable.ic_person)
            .setContentTitle("${f.name}回好了")
            .setContentText("${f.count} 条新消息 · 点开看看")
            .setLargeIcon(image)
            .addPerson(person)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setTimeoutAfter(8_000L)
            .setContentIntent(open(EXTRA_CONVERSATION, f.conversationId))
            .promoteToIsland("${f.count} 条新消息")
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(ID_FINISHED, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun channels() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_MESSAGES, "TA 的消息", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "TA 发给你、你还没看到的消息：它自己想起来的，和你走开时它写完的回复"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_LETTERS, "信", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "TA 写给你的信寄到了"
            },
        )
        // Low: it is only there while a reply is being written, and the app needs it up from before
        // the person leaves (ReplyKeeper).
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_WORKING, "正在回复", NotificationManager.IMPORTANCE_LOW).apply {
                description = "TA 写回复的时候一直在，写完就消失；它在的时候，切走或者锁屏，这段回复也写得完"
                setShowBadge(false)
            },
        )
        // A channel's importance cannot be raised in code once created. The old "calls" channel
        // was LOW, which keeps CallStyle out of the platform's high-priority call ranking (and the
        // ROM's call island). A NEW channel id forces a fresh DEFAULT-importance channel for
        // everyone, including people who already installed an earlier build.
        manager.deleteNotificationChannel(CHANNEL_CALLS_LEGACY)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_CALLS, "通话", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "和 TA 打电话时一直在，能从这里挂断；挂了就消失"
                setShowBadge(false)
            },
        )
        manager.createNotificationChannel(NotificationChannel(CHANNEL_INCOMING, "TA 主动来电", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "已允许的 TA 邀请你语音通话；接听后才打开话筒"
            setSound(android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE),
                android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
            enableVibration(true)
        })
        // Minimum: it is there all day, every day (KeepAliveService), so it must never make a
        // sound, never show a badge, and sit at the very bottom of the shade.
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_KEEPALIVE, "未央", NotificationManager.IMPORTANCE_MIN).apply {
                description = "不因你走开，而错过一封信、一通来电，或一句回音"
                setShowBadge(false)
            },
        )
    }

    fun incomingAllowed(): Boolean = allowed() &&
        context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL_INCOMING)?.importance != NotificationManager.IMPORTANCE_NONE

    fun incoming(ta: CompanionEntity, row: com.cleo.cleos.data.db.IncomingCallEntity, persistent: Boolean = false) {
        fun open(answer: Boolean) = PendingIntent.getActivity(context, 0,
            Intent(context,MainActivity::class.java)
                .setData(android.net.Uri.parse("cleos://incoming/${row.id}/${if(answer) "answer" else "open"}"))
                .putExtra(EXTRA_INCOMING,row.id).putExtra(EXTRA_ANSWER,answer)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun dismiss(status: String) = PendingIntent.getBroadcast(context,0,
            Intent(context,IncomingCallReceiver::class.java)
                .setData(android.net.Uri.parse("cleos://incoming/${row.id}/$status"))
                .putExtra(EXTRA_INCOMING,row.id).putExtra("outcome",status),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val alert = PendingIntent.getActivity(context, 0,
            Intent(context, IncomingCallActivity::class.java)
                .setData(android.net.Uri.parse("cleos://incoming/${row.id}/alert"))
                .putExtra(EXTRA_INCOMING,row.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val person=Person.Builder().setName(com.cleo.cleos.ai.IncomingAlertRules.title(ta.name)).setImportant(true)
            .apply { avatar(ta)?.let { setIcon(IconCompat.createWithBitmap(it)) } }.build()
        fun builder(fullScreen: Boolean = persistent)=NotificationCompat.Builder(context,CHANNEL_INCOMING)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call).setContentTitle(com.cleo.cleos.ai.IncomingAlertRules.title(ta.name))
            .setContentText("等待接听 · 接听后才打开话筒").setSubText("语音来电").setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open(false)).setDeleteIntent(dismiss("missed"))
            .setOnlyAlertOnce(true).setOngoing(true).setAutoCancel(false)
            .setTimeoutAfter((row.expiresAt-System.currentTimeMillis()).coerceAtLeast(1))
            .apply { if(fullScreen) setFullScreenIntent(alert,true) }
        fun compatible(fullScreen: Boolean)=builder(fullScreen)
            .setStyle(NotificationCompat.BigTextStyle().bigText("等待接听 · 接听后才打开话筒\n${row.reason}"))
            .apply { avatar(ta)?.let { setLargeIcon(it) } }
            .addAction(android.R.drawable.ic_menu_close_clear_cancel,"拒绝",dismiss("declined"))
            .addAction(android.R.drawable.stat_sys_phone_call,"接听",open(true))
            .build().apply { flags=flags or android.app.Notification.FLAG_INSISTENT }
        val manager=NotificationManagerCompat.from(context)
        try {
            val notification=builder()
                .setStyle(NotificationCompat.CallStyle.forIncomingCall(person,dismiss("declined"),open(true)))
                .build().apply { flags=flags or android.app.Notification.FLAG_INSISTENT }
            manager.notify("incoming_call",1,notification)
        } catch (_: IllegalArgumentException) {
            // Some ROMs reject standalone CallStyle. Keep the same clear title and answer actions.
            try { manager.notify("incoming_call",1,compatible(persistent)) }
            catch (_: SecurityException) { manager.notify("incoming_call",1,compatible(false)) }
        } catch (_: SecurityException) {
            // A revoked/unsupported full-screen permission must not lose an otherwise valid call.
            manager.notify("incoming_call",1,compatible(false))
        }
    }
    fun cancelIncoming() { NotificationManagerCompat.from(context).cancel("incoming_call",1) }

    /**
     * What CallService shows while a call is on: who it is with, how long it has gone on once the
     * TA picked up ([since]; null while it rings), and a button that hangs up.
     *
     * Uses the standard Android ongoing-call style ([NotificationCompat.CallStyle.forOngoingCall]).
     * That is what lets a ROM which maps the platform "call" scenario onto its island (Xiaomi
     * 超级岛 on HyperOS 4) show this call up top without a per-app integration. [avatar] is a file
     * name inside [images]; [avatarEmoji] is the fallback when the TA has no picture. ROMs that
     * reject a standalone CallStyle fall back to the plain ongoing call below.
     */
    fun calling(name: String, since: Long?, hangUp: PendingIntent, avatar: String? = null, avatarEmoji: String? = null): android.app.Notification {
        val person = Person.Builder()
            .setName(name)
            .setKey("ta-call-$name")
            .setImportant(true)
            .apply {
                avatarBitmap(avatar)?.let { setIcon(IconCompat.createWithBitmap(it)) }
                    ?: avatarEmoji?.takeIf { it.isNotBlank() }?.let { setIcon(IconCompat.createWithBitmap(emojiBitmap(it))) }
            }
            .build()
        val open = PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_CALL, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // The TA's picture becomes the notification's large icon so the expanded island shows the
        // face; the small icon is a head silhouette (Android forces small icons to one colour, so a
        // real photo cannot go in the collapsed chip).
        val avatar = avatarBitmap(avatar) ?: avatarEmoji?.takeIf { it.isNotBlank() }?.let { emojiBitmap(it) }
        fun base() = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(R.drawable.ic_person)
            // The TA's name is the whole title; the island's own timer already shows the duration,
            // so the old "点这里回到电话" subtitle is dropped to keep the card clean.
            .setContentTitle(name)
            .setContentText(if (since == null) "正在呼叫…" else "")
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .apply {
                avatar?.let { setLargeIcon(it) }
                if (since != null) {
                    setWhen(since)
                    setShowWhen(true)
                    setUsesChronometer(true)
                }
            }
            .setContentIntent(open)
        val islandText = if (since == null) "呼叫中" else "通话中"
        return try {
            // The standard ongoing-call style renders exactly the familiar layout: the TA's round
            // avatar on the left, the name/duration in the middle, and ONE round hang-up button on
            // the right. Adding a second explicit 挂断 action duplicates that button into two side-
            // by-side pills, so we let CallStyle own the single hang-up key.
            base()
                .addPerson(person)
                .setStyle(NotificationCompat.CallStyle.forOngoingCall(person, hangUp))
                .promoteToIsland(islandText)
                .build()
        } catch (_: IllegalArgumentException) {
            // Some ROMs reject standalone CallStyle. Keep a clear ongoing call + one hang-up.
            base().addAction(R.drawable.ic_call_end, "挂断", hangUp).promoteToIsland(islandText).build()
        }
    }

    /** A TA with no picture still gets a circular avatar with its emoji, for CallStyle. */
    private fun emojiBitmap(emoji: String): Bitmap {
        val size = AVATAR_PX
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E8E2F5")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.apply {
            color = Color.parseColor("#4A3B6B")
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            textSize = size * 0.5f
        }
        val text = emoji.take(2)
        val fm = paint.fontMetrics
        canvas.drawText(text, size / 2f, size / 2f - (fm.ascent + fm.descent) / 2f, paint)
        return bmp
    }

    /** The TA's picture for the ongoing-call notification, from a file name inside [images]. */
    private fun avatarBitmap(name: String?): Bitmap? {
        val file = name?.let(images::file)?.takeIf { it.exists() } ?: return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= AVATAR_PX) sample *= 2
            val full = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val side = minOf(full.width, full.height)
            val square = Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side)
            Bitmap.createScaledBitmap(square, AVATAR_PX, AVATAR_PX, true)
        }.getOrNull()
    }

    /**
     * Android 16 (API 36) Live Updates: asks the system to promote this ongoing notification to a
     * "chip"/island. What it actually looks like is decided by the system/OEM (on HyperOS 4 this is
     * the 超级岛), so we only request the promotion and supply the short text shown on the island.
     * No OEM SDK, no developer verification. The user can turn this off in settings; the toggle is
     * mirrored into [islandEnabled] from CleosApp.
     */
    private fun NotificationCompat.Builder.promoteToIsland(shortText: String, allowed: Boolean = true): NotificationCompat.Builder {
        if (!allowed || !islandEnabled || Build.VERSION.SDK_INT < 36) return this
        val manager = context.getSystemService(NotificationManager::class.java) ?: return this
        if (!manager.canPostPromotedNotifications()) return this
        return runCatching {
            setShortCriticalText(shortText)
            setRequestPromotedOngoing(true)
        }.getOrElse { this }
    }

    /** False when notifications are off for the app, or (Android 13 on) not allowed yet. */
    fun allowed(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /**
     * What ReplyKeeper shows while it keeps the app running. Several TAs may be replying at once,
     * so this is deliberately generic; the small icon is a person silhouette (Android forces small
     * icons to one colour, so a real photo cannot go there) and the content intent returns home.
     *
     * Deliberately NOT promoted unless [replyIslandEnabled]: a promoted notification is drawn by the
     * ROM as an activity card — on HyperOS a solid dark slab — and this one lives for as long as the
     * reply takes, so it sat in the shade as a black card among glass ones. Left unpromoted it is an
     * ordinary notification; the short "N 条新消息" flash still goes up to the island.
     */
    fun working(): android.app.Notification = NotificationCompat.Builder(context, CHANNEL_WORKING)
        .setSmallIcon(R.drawable.ic_person)
        .setContentTitle("正在回你…")
        .setContentText("写完就走，写好的会发给你")
        .setOngoing(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        .setContentIntent(
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .promoteToIsland("正在回复", allowed = replyIslandEnabled)
        .build()

    /**
     * What KeepAliveService shows, and the whole reason it exists: a quiet line in the shade,
     * all day, that lifts the process's priority so the phone lets it live while the person is
     * elsewhere. The text says what it is for, since a permanent notification the person cannot
     * account for is one they turn off.
     */
    fun keepAlive(): android.app.Notification = NotificationCompat.Builder(context, CHANNEL_KEEPALIVE)
        .setSmallIcon(R.drawable.ic_person)
        .setContentTitle("未央")
        .setContentText("夜雨敲窗纸，残灯未肯眠。")
        .setOngoing(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setContentIntent(
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .build()

    /**
     * [sent]: what the TA has said on its own in [conversationId] since the person last wrote there,
     * oldest first. One notification per conversation, so a later one replaces the earlier: it
     * carries the earlier messages along rather than dropping them from the shade.
     */
    fun messages(ta: CompanionEntity, conversationId: Long, sent: List<MessageEntity>) {
        if (sent.isEmpty() || !allowed()) return
        val name = ta.name.trim().ifEmpty { "TA" }
        val them = Person.Builder()
            .setName(name)
            .setKey("ta-${ta.id}")
            .apply { avatar(ta)?.let { setIcon(IconCompat.createWithBitmap(it)) } }
            .build()
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("我").build())
        fun preview(m: MessageEntity) = if (m.letterId != null) "给你写了一封信，点开拆信。" else if (m.audio != null) "[语音] ${m.content}" else StickerText.plain(m.content)
        for (m in sent) style.addMessage(preview(m), m.createdAt, them)
        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_person)
            .setContentTitle(name)
            .setContentText(preview(sent.last()))
            .setStyle(style)
            .setLargeIcon(avatar(ta))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open(EXTRA_CONVERSATION, conversationId))
            .build()
        post(TAG_CONVERSATION, conversationId, notification)
    }

    fun letter(ta: CompanionEntity, letter: LetterEntity) {
        if (!allowed()) return
        val name = ta.name.trim().ifEmpty { "TA" }
        val notification = NotificationCompat.Builder(context, CHANNEL_LETTERS)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(name)
            .setContentText("给你写了一封信，在信箱里。")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .apply { avatar(ta)?.let { setLargeIcon(it) } }
            .setContentIntent(open(EXTRA_LETTER, letter.id))
            .build()
        post(TAG_LETTER, letter.id, notification)
    }

    private fun post(tag: String, id: Long, notification: android.app.Notification) {
        try {
            NotificationManagerCompat.from(context).notify(tag, id.toInt(), notification)
        } catch (_: SecurityException) {
            // The permission was taken back between the check and now.
        }
    }

    private fun open(extra: String, id: Long): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(extra, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            (extra.hashCode() * 31 + id).toInt(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** The TA's picture, small and square; none for an emoji or the initial. */
    private fun avatar(ta: CompanionEntity): Bitmap? {
        val file = ta.avatar?.let(images::file)?.takeIf { it.exists() } ?: return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= AVATAR_PX) sample *= 2
            val full = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val side = minOf(full.width, full.height)
            val square = Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side)
            Bitmap.createScaledBitmap(square, AVATAR_PX, AVATAR_PX, true)
        }.getOrNull()
    }

    companion object {
        const val CHANNEL_MESSAGES = "ta_messages"
        const val CHANNEL_LETTERS = "letters"
        const val CHANNEL_WORKING = "replying"
        const val CHANNEL_CALLS = "calls_v2"
        const val CHANNEL_CALLS_LEGACY = "calls"
        const val CHANNEL_INCOMING = "incoming_calls"
        const val CHANNEL_KEEPALIVE = "keepalive"
        const val EXTRA_INCOMING = "incoming_invitation"
        const val EXTRA_ANSWER = "answer_incoming"
        const val EXTRA_CALL = "open_call"
        const val EXTRA_CONVERSATION = "conversation"
        const val EXTRA_LETTER = "letter"
        private const val TAG_CONVERSATION = "conversation"
        private const val TAG_LETTER = "letter"
        private const val ID_FINISHED = 9
        private const val AVATAR_PX = 128
    }
}
