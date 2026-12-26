package inc.`fun`.joyride

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import inc.`fun`.joyride.skydive.Diary
import inc.`fun`.joyride.skydive.Lane
import inc.`fun`.joyride.skydive.Look
import inc.`fun`.joyride.skydive.Outside
import inc.`fun`.joyride.skydive.Provider
import inc.`fun`.joyride.skydive.Request
import inc.`fun`.joyride.skydive.Role
import inc.`fun`.joyride.skydive.Said
import inc.`fun`.joyride.skydive.ServerChat
import inc.`fun`.joyride.skydive.SkydiveForeground
import inc.`fun`.joyride.skydive.Talk
import inc.`fun`.joyride.skydive.Turn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Works on [Tasks] without a session, one after the other. It is the conversation side of Halo and nothing else: it can answer, search the web and
 * read old talks. So nothing that it repeats after an interruption can happen twice. What needs the screen, a call, a text or a yes waits for the user.
 */
internal object TaskRun {
    private const val CHANNEL = "tasks"
    // Without a sound, because it only says that something goes on.
    private const val QUIET = "tasks_running"
    private const val JOB = 1
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    // Android can start the service and the job at the same time.
    private val turn = Mutex()
    private var tasks: Tasks? = null

    // Like the talks, never in a backup.
    @Synchronized fun tasks(context: Context) = tasks ?: Tasks(File(context.noBackupFilesDir, "tasks")).also {
        // Nothing can work on one yet, because this is the first time that anyone asks.
        it.recover(context.getString(R.string.task_stuck))
        tasks = it
        // Android forgets the job when the user stops the app in its settings.
        if (it.all().any { task -> task.state == Tasks.State.QUEUED }) later(context)
    }

    /** Keeps [request] for the [talk] and begins with it. Call it while Halo may start a service, such as during a session. */
    fun add(context: Context, talk: Long, request: String, typed: Boolean = false, shared: String = "", destination: String = "") {
        val queue = tasks(context)
        if (shared.isEmpty()) {
            queue.add(talk, request, typed)
            later(context)
        } else synchronized(queue) {
            // Secure a retry before committing outside content. The job takes this same lock in next().
            check(later(context))
            queue.add(talk, request, typed, shared, destination)
        }
        // Without it, the job does the work.
        try { context.startForegroundService(Intent(context, TaskService::class.java)) }
        catch (e: RuntimeException) { Diary.note("no service for tasks: " + e.javaClass.simpleName) }
    }

    /** Android starts this again when there is a network, also after it ended Halo or the phone was off. */
    fun later(context: Context) = context.getSystemService(JobScheduler::class.java)!!.schedule(
        JobInfo.Builder(JOB, ComponentName(context, TaskJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(60_000).setPersisted(true).build()) == JobScheduler.RESULT_SUCCESS

    /** Works until nothing is left that can go on. [done] learns whether something has to be tried again later. End it with cancel. */
    fun start(context: Context, done: (Boolean) -> Unit): Job {
        val app = context.applicationContext
        return scope.launch {
            var again = true
            try {
                turn.withLock { do { val next = tasks(app).next() } while (next != null && one(app, next)) }
                again = tasks(app).all().any { it.state == Tasks.State.QUEUED }
            } finally { withContext(NonCancellable + Dispatchers.Main) { done(again) } }
        }
    }

    /** False when it has to be tried again later. */
    private suspend fun one(context: Context, task: Tasks.Task): Boolean {
        val tasks = tasks(context)
        // Of its own, because the one of a [Talk] never ends by itself.
        val mine = SupervisorJob()
        var end: (() -> Tasks.Task?)? = null
        var sources = emptyList<Said.Source>()
        try {
            val look = Look(context)
            val plan = look.talk == Provider.CHATGPT
            val shared = task.shared.isNotEmpty()
            val login = if (plan) ChatLogin(context) else null
            val server = if (plan) null else ServerSettings(context)
            fun changed() = shared && (!look.keepTalks || task.destination != (login?.destination ?: server!!.destination))
            if (changed()) {
                end = { tasks.fail(task.id, context.getString(R.string.share_changed)) }
                return true
            }
            val briefing = if (shared) "" else Briefing.collect(context, workflows = false)
            val role = if (shared) Role.SHARED else if (task.typed) Role.TALK else Role.BACK
            val chat = if (login != null) Outside.now.plan({ refresh ->
                login.access(refresh).also { if (changed()) throw ServerChat.Refused(401) }
            }, briefing, role) else server!!.let {
                // Read the address, key and model from the same settings revision.
                val saved = it.store.all
                if (shared && task.destination != "server:" + (saved["generation"] ?: "")) {
                    end = { tasks.fail(task.id, context.getString(R.string.share_changed)) }
                    return true
                }
                Outside.now.chat(saved["address"] as? String ?: "", it.key(saved), saved["model"] as? String ?: "", briefing, role)
            }
            chat.history = task.steps
            val talks = Talks.of(context)
            val before = withContext(Dispatchers.IO) { talks.one(task.talk).get() } ?: return true.also { tasks.cancel(task.id) }
            val talk = Talk(CoroutineScope(Dispatchers.Default + mine), { chat }, { body ->
                // Everything until here is done. A task that is gone by now was cancelled.
                tasks.step(task.id, chat.history) ?: throw CancellationException()
                send(chat, body, role.limit)
            }, { 0 }, { "Said before in this talk, for \"that\" and \"it\" only:\n" + before.recent.dropLastWhile { it.you && it.text == task.request }.joinToString("\n") { "> $it" } + "\n\n" }, {}, talks::find,
                { text, from -> sources = from; end = { tasks.complete(task.id, text) } },
                { end = { tasks.wait(task.id, context.getString(R.string.task_needs_you)) } },
                { _, e -> end = {
                    Diary.note("task failed: " + e.javaClass.simpleName)
                    // Without a network, or with a server that is busy, it goes on later.
                    when {
                        changed() -> tasks.fail(task.id, context.getString(R.string.share_changed))
                        shared && e is Talk.UnexpectedTool -> tasks.fail(task.id, context.getString(R.string.share_reply_failed))
                        e is ServerChat.Refused && e.status in 400..403 -> tasks.fail(task.id, context.getString(R.string.task_refused))
                        else -> null
                    }
                } }).also { it.rounds = 12; it.resumed = task.steps != "[]" }
            talk.shared = task.shared
            talk.ask(Request(Turn("", 0, false, null, null), Lane.ASK, task.request))
            talk.done()
        } finally {
            mine.cancel()
            withContext(NonCancellable) {
                val now = end?.invoke()
                if (now != null) tell(context, now, sources)
                // Counted, so that one that never works ends some day.
                else if (tasks.one(task.id)?.state == Tasks.State.RUNNING) {
                    tasks.recover(context.getString(R.string.task_stuck))
                    tasks.one(task.id)?.takeIf { it.state == Tasks.State.FAILED }?.let { tell(context, it, sources) }
                }
            }
        }
        return tasks.one(task.id)?.state != Tasks.State.QUEUED
    }

    private suspend fun send(chat: ServerChat, body: JSONObject, limit: Long): JSONObject = withTimeoutOrNull(limit) {
        // A blocking read can outlive disconnect, so nobody waits for it.
        val request = ServerChat.Call { isActive }
        val answer = scope.async(Dispatchers.IO) { chat.send(body, request) }
        try { answer.await() } catch (e: CancellationException) {
            answer.cancel()
            scope.launch(NonCancellable + Dispatchers.IO) { runCatching { request.connection?.disconnect() } }
            throw e
        }
    } ?: throw IOException()

    /** The result goes to its talk, and then the user hears of it. */
    private suspend fun tell(context: Context, task: Tasks.Task, sources: List<Said.Source>) {
        // A session that goes on in the same talk writes it itself.
        val live = withContext(Dispatchers.Main) { SkydiveForeground.active?.result(task.talk, task.result, sources) == true }
        if (live || withContext(Dispatchers.IO) { Talks.of(context).add(task.talk, task.result, sources).get() }) tasks(context).told(task.id)
        // It was deleted meanwhile, such as for the next person.
        if (tasks(context).one(task.id) == null) return
        // They are looking at it.
        if (withContext(Dispatchers.Main) { MainActivity.arrived(task.talk) }) return
        context.getSystemService(NotificationManager::class.java)!!.notify("task", task.id.hashCode(), note(context, when (task.state) {
            Tasks.State.COMPLETED -> R.string.task_done
            Tasks.State.WAITING -> R.string.task_waits
            else -> R.string.task_failed
        }).setContentText(task.result).setStyle(Notification.BigTextStyle().bigText(task.result)).setAutoCancel(true)
            // Anyone can see a locked phone.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(PendingIntent.getActivity(context, task.id.hashCode(), Intent(context, MainActivity::class.java).putExtra(SkydiveForeground.TALK, task.talk),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
    }

    fun note(context: Context, title: Int, quiet: Boolean = false): Notification.Builder {
        val channel = if (quiet) QUIET else CHANNEL
        context.getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel(channel, context.getString(if (quiet) R.string.task_channel_running else R.string.task_channel), if (quiet) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT))
        return Notification.Builder(context, channel).setSmallIcon(R.drawable.notification_cursor).setContentTitle(context.getString(title))
    }

    /** Someone else uses Halo from now on. False when something is still there. */
    fun forget(context: Context): Boolean {
        val gone = tasks(context).delete(null)
        // They hold what the last person asked for.
        context.getSystemService(NotificationManager::class.java)!!.run { activeNotifications.filter { it.tag == "task" }.forEach { cancel(it.tag, it.id) } }
        return gone
    }

    /** The user stopped everything that goes on in the background. */
    fun cancel(context: Context) = tasks(context).run { all().forEach { if (it.state != Tasks.State.WAITING) cancel(it.id) } }
}

/** Keeps Halo alive while [TaskRun] works. Android allows this for six hours a day, and the job goes on after that. */
class TaskService : Service() {
    private val works = mutableListOf<Job>()
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val stop = PendingIntent.getService(this, 1, Intent(this, TaskService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        try {
            startForeground(3, TaskRun.note(this, R.string.task_running, quiet = true).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(null, getString(R.string.task_stop), stop).build()).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: RuntimeException) {
            // The six hours are used up. The job does the rest.
            Diary.note("no service for tasks: " + e.javaClass.simpleName)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == "stop") {
            TaskRun.cancel(this)
            works.forEach { it.cancel() }
        }
        works.add(TaskRun.start(this) { again ->
            if (again) TaskRun.later(this)
            stopSelf(startId)
        })
        return START_NOT_STICKY
    }
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()
    override fun onDestroy() {
        works.forEach { it.cancel() }
        super.onDestroy()
    }
}

/** Goes on with what is left. */
class TaskJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(job: JobParameters): Boolean {
        // Android waits longer before each new try.
        work = TaskRun.start(this) { again -> jobFinished(job, again) }
        return true
    }
    // True: Android starts it again.
    override fun onStopJob(job: JobParameters) = true.also { work?.cancel() }
}
