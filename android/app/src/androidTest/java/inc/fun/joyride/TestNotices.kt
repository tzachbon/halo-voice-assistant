package inc.`fun`.joyride

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.app.UiAutomation
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry

/** Notifications that Halo posts itself in a test, as a messaging app would. [replies] gets what was answered. */
internal class TestNotices(private val context: Context) : AutoCloseable {
    private val manager = context.getSystemService(NotificationManager::class.java)!!
    private val action = "${context.packageName}.TEST_REPLY"
    val replies = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            replies.add("${intent.getStringExtra("to")}: ${RemoteInput.getResultsFromIntent(intent)?.getCharSequence("answer")}")
        }
    }

    init {
        shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        shell("cmd notification allow_listener ${NotificationAccess.name(context).flattenToString()}")
        manager.createNotificationChannel(NotificationChannel("test", "Test", NotificationManager.IMPORTANCE_LOW))
        context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        until("Android to connect Halo") { NotificationAccess.instance != null }
    }

    fun builder(title: String, text: String): Notification.Builder = Notification.Builder(context, "test").setSmallIcon(Icon.createWithResource(context, R.mipmap.ic_launcher)).setContentTitle(title).setContentText(text)

    /** A message from [from]. The one with the same [id] is replaced, as when the app shows another chat there. */
    fun message(id: Int, from: String, text: String, group: String? = null, chat: String? = null) = chat(id, from, listOf(text), group = group, chat = chat)
    /** The user wrote the message with the number [mine] themselves. */
    fun chat(id: Int, from: String, texts: List<String>, mine: Int = -1, group: String? = null, chat: String? = null) {
        val text = texts.last()
        val intent = PendingIntent.getBroadcast(context, id, Intent(action).setPackage(context.packageName).putExtra("to", from), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val style = Notification.MessagingStyle(Person.Builder().setName("Me").build())
        for ((i, line) in texts.withIndex()) style.addMessage(line, 1_000L * (i + 1), if (i == mine) null else Person.Builder().setName(from.ifEmpty { null }).build())
        if (group != null) style.setConversationTitle(group.ifEmpty { null }).setGroupConversation(true)
        post(id, builder(from, text).setStyle(style).setShortcutId(chat).addAction(Notification.Action.Builder(null, "Reply", intent)
            .addRemoteInput(RemoteInput.Builder("answer").setLabel("Reply").build()).setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY).build()).build())
    }
    fun post(id: Int, notification: Notification) {
        val before = listed(id)
        manager.notify("halo-test", id, notification)
        // Android tells listeners a moment after it shows one.
        until("the notification") { listed(id).let { it != null && it != before } }
    }
    fun shown(id: Int) = manager.activeNotifications.any { it.tag == "halo-test" && it.id == id }
    /** When the one that Halo can read now was posted. */
    private fun listed(id: Int) = NotificationAccess.instance?.activeNotifications?.firstOrNull { it.tag == "halo-test" && it.id == id }?.postTime
    fun cancel(id: Int) { manager.cancel("halo-test", id); until("it to be gone") { !shown(id) && listed(id) == null } }

    override fun close() {
        manager.activeNotifications.filter { it.tag == "halo-test" }.forEach { manager.cancel(it.tag, it.id) }
        context.unregisterReceiver(receiver)
        manager.deleteNotificationChannel("test")
        shell("cmd notification disallow_listener ${NotificationAccess.name(context).flattenToString()}")
        // Otherwise the next test takes this connection for its own, and it ends in the middle.
        until("Android to disconnect Halo") { NotificationAccess.instance == null }
    }

    companion object {
        // Without this flag, Android turns Halo Controls off, and that ends a session.
        fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).executeShellCommand(command)).use { String(it.readBytes()) }
        fun until(what: String, ready: () -> Boolean) {
            val end = SystemClock.uptimeMillis() + 10_000
            while (!ready()) { check(SystemClock.uptimeMillis() < end) { "Never saw $what" }; SystemClock.sleep(50) }
        }
    }
}
