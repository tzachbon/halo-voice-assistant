package inc.`fun`.joyride

import android.Manifest
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.StatusBarManager
import android.app.role.RoleManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.*
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.animation.DecelerateInterpolator
import android.widget.*
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.ComponentActivity
import androidx.browser.auth.AuthTabIntent
import androidx.browser.customtabs.CustomTabsClient
import inc.`fun`.joyride.art.*
import inc.`fun`.joyride.skydive.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import java.net.UnknownHostException

/** What Home says about the last sync, once nothing else is there and no session runs. It goes away with the problem. */
internal fun notice(message: String, live: Boolean, ended: Boolean, outcome: CloudCopy.Outcome?): Int? = when {
    live || message.isNotEmpty() -> null
    ended -> R.string.user_ended
    outcome == CloudCopy.Outcome.TOO_LONG -> R.string.user_too_long_help
    else -> null
}

class MainActivity : ComponentActivity() {
    // Only the state-checked loopback request can authenticate the user.
    private val authTab = AuthTabIntent.registerActivityResultLauncher(this) { result ->
        if (result.resultCode == AuthTabIntent.RESULT_CANCELED) cancelCallback?.invoke()
    }
    private enum class Page { WELCOME, USER, PROVIDERS, SIGN_IN, SERVER, VOICE_SERVER, OWN_VOICE, ACCESS, ASSISTANT, HOME, SETTINGS, TALKS }
    private val login by lazy { ChatLogin(applicationContext) }
    private val memory by lazy { Memory(this) }
    private val user by lazy { HaloUser(applicationContext) }
    private val setup by lazy { getSharedPreferences("setup", MODE_PRIVATE) }
    private val live get() = SkydiveForeground.active != null
    private val connected get() = SkydiveWindows.instance != null
    private val controls by lazy { ComponentName(this, SkydiveWindows::class.java) }
    private val accessGuide = AccessGuide.current()
    // A service can still be enabled while Android is rebinding it after an update.
    private val controlsEnabled get() = connected || isServiceEnabled(contentResolver, controls)
    private val isAssistant get() = getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
    private val offerAssistant get() = !setup.getBoolean("asked_assistant", false)
    private val controlsWait = ControlsWait()
    private val main = Handler(Looper.getMainLooper())
    private val reconnectTimeout = Runnable { refresh() }
    private val back = OnBackInvokedCallback { goBack() }
    private lateinit var container: ScrollView
    private lateinit var pages: FrameLayout
    private val current get() = pages.getChildAt(pages.childCount - 1)
    private lateinit var page: Page
    private var awaitingLogin = false
    private enum class AccessStep { INTRO, GUIDE, RETRY }
    private var accessStep = AccessStep.INTRO
        set(step) {
            // The stock Android steps can scroll, so start each one at its title.
            if (step != field && accessGuide == AccessGuide.ANDROID) container.scrollTo(0, 0)
            field = step
        }
    private val look by lazy { Look(this) }
    private val finished get() = setup.getBoolean("finished", false)
    // Without this, a setup that was left halfway would go on with ChatGPT, also for someone who had picked their own server.
    private val chosen get() = finished || setup.getBoolean("providers", false)
    private val needsLogin get() = look.chatGpt && !login.signedIn
    // What the user picked. It counts once everything it needs is there, so going back keeps the old choice.
    private var brain = Provider.CHATGPT
    private var voice = Provider.CHATGPT
    // Null in the first setup until the user picks it. Until then it is whoever sees the screen.
    private var talk: Provider? = null
    private val choice get() = Choice(brain, voice, talk)
    // The user came from the Providers page and goes back there.
    private var choosing = false
    // Setup can run again after it was finished. It ends on Home.
    private var replaying = false
    private val firstSetup get() = !finished || replaying
    private val needsUser get() = setup.getBoolean("needs_user", false)
    // They have a voice of their own, or said that the phone should read.
    private var voiceSettled = false
    // The user was asked to choose the assistant. Halo starts when they come back with it chosen.
    private var awaitingAssistant = false
    private var widgetStart = false
    private var offerWidget = false
    private var pendingStart = false
    // On the Talks page, the one that is open. Null for the list.
    private var openTalk: Long? = null
    // The talk that the session goes on with once it can start.
    private var nextTalk: Long? = null
    private var dialog: AlertDialog? = null
    // Stays until the phone is cleared, so nothing personal can be opened or changed meanwhile.
    private var waiting: AlertDialog? = null
    private var wasLive = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        container = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            setOnApplyWindowInsetsListener { v, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or
                    WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                val pad = ((windowManager.currentWindowMetrics.bounds.width() - safe.left - safe.right - dp(520)) / 2).coerceAtLeast(0)
                v.setPadding(safe.left + pad, safe.top, safe.right + pad, safe.bottom)
                insets
            }
        }
        pages = FrameLayout(this)
        container.addView(pages, MATCH_PARENT, MATCH_PARENT)
        setContentView(container)
        val tidied = user.unfinished
        // Android ended Halo while it was clearing the phone.
        if (tidied) runCatching { user.tidy() }.onFailure { android.util.Log.w("Joyride", "Not cleared: " + it.javaClass.simpleName) }
        awaitingLogin = state?.getBoolean("awaitingLogin") ?: signing
        accessStep = state?.getString("accessStep")?.let(AccessStep::valueOf) ?: AccessStep.INTRO
        pendingStart = state?.getBoolean("pendingStart") == true
        controlsWait.deadline = state?.getLong("controlsDeadline") ?: 0L
        awaitingAssistant = state?.getBoolean("awaitingAssistant") == true
        widgetStart = state?.getBoolean("widgetStart") ?: isWidgetStart(intent)
        val stored = state?.takeUnless { tidied }
        brain = stored?.getString("brain")?.let(Provider::valueOf) ?: look.brain
        voice = stored?.getString("voice")?.let(Provider::valueOf) ?: look.voice
        // Someone who updates gets a value of their own once, so a later change of the other two doesn't move it.
        if (finished) look.talk = look.talk
        talk = stored?.getString("talk")?.let(Provider::valueOf) ?: look.picked.takeIf { stored == null || finished }
        choosing = state?.getBoolean("choosing") == true
        replaying = state?.getBoolean("replaying") == true
        voiceSettled = state?.getBoolean("voiceSettled") == true
        openTalk = state?.takeIf { it.containsKey("openTalk") }?.getLong("openTalk")
        nextTalk = state?.takeIf { it.containsKey("nextTalk") }?.getLong("nextTalk")
        val saved = state?.getString("page")?.let(Page::valueOf)
        show(when {
            tidied && user.available -> Page.USER
            live -> if (saved == Page.SETTINGS) saved else Page.HOME
            saved != null -> saved
            !setup.getBoolean("welcomed", false) -> Page.WELCOME
            // Closing Halo is no answer to whose data this is.
            user.foreign -> Page.USER
            // People who finished setup before Halo users existed see it once.
            user.available && !user.loggedIn && !setup.getBoolean("asked_user", false) && !(finished && widgetStart) -> Page.USER
            needsLogin -> if (finished) Page.SIGN_IN else Page.PROVIDERS
            !finished -> if (chosen) Page.ACCESS else Page.PROVIDERS
            // People who finished setup before this step existed see it once.
            !widgetStart && !isAssistant && offerAssistant -> Page.ASSISTANT
            else -> Page.HOME
        })
        if (state == null) openFrom(intent)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("page", page.name)
        out.putBoolean("awaitingLogin", awaitingLogin)
        out.putString("brain", brain.name)
        out.putString("voice", voice.name)
        out.putString("talk", talk?.name)
        out.putBoolean("choosing", choosing)
        out.putBoolean("replaying", replaying)
        out.putBoolean("voiceSettled", voiceSettled)
        out.putString("accessStep", accessStep.name)
        out.putBoolean("awaitingAssistant", awaitingAssistant)
        out.putBoolean("widgetStart", widgetStart)
        out.putBoolean("pendingStart", pendingStart)
        out.putLong("controlsDeadline", controlsWait.deadline)
        openTalk?.let { out.putLong("openTalk", it) }
        nextTalk?.let { out.putLong("nextTalk", it) }
    }

    private fun show(next: Page, rebuild: Boolean = false) {
        if (::page.isInitialized && page == next && !rebuild) return
        offerWidget = false
        if (next != Page.ASSISTANT) awaitingAssistant = false
        page = next
        if (next == Page.WELCOME) replaying = true else if (next == Page.HOME) replaying = false
        val intro = (current as? WelcomeView)?.takeIf {
            (next == Page.PROVIDERS || next == Page.USER) && it.width > 0 && ValueAnimator.areAnimatorsEnabled()
        }
        if (intro == null) pages.removeAllViews()
        val screen = when (next) {
            Page.WELCOME -> WelcomeView(this, memory.name) {
                // Only a Halo that was never opened before. Someone who updates can be anywhere in setup, and must not be locked out.
                if (user.available && !setup.getBoolean("welcomed", false)) setup.edit().putBoolean("needs_user", true).apply()
                setup.edit().putBoolean("welcomed", true).apply()
                show(if (user.loggedIn && !user.foreign || !user.available) Page.PROVIDERS else Page.USER)
            }
            // A new Halo needs a user, also after they left.
            Page.USER -> UserView(this, user, ::goBack, if (needsUser) null else ::afterUser, ::afterUser)
            Page.PROVIDERS -> ProvidersView(this, ::choice, ::connections, ::providersNote, first = firstSetup, pick = { new ->
                if (!live) {
                    brain = new.brain
                    voice = new.voice
                    talk = new.picked
                    if (firstSetup) refresh() else advance()
                }
            }, next = ::advance, back = ::goBack)
            Page.SERVER -> serverPage(speech = false)
            Page.VOICE_SERVER -> serverPage(speech = true)
            Page.OWN_VOICE -> OwnVoiceView(this, ownVoice, ::checkOwnVoice, ::advance, ::goBack)
            Page.SIGN_IN -> SetupView(this, false, ::goBack, ::signIn) {}
            Page.ACCESS -> SetupView(this, true, ::goBack, ::enableAccess, ::skip)
            Page.ASSISTANT -> SetupView(this, true, ::finishAssistant, {
                if (isAssistant) meetHalo() else openAssistantSettings()
            }, ::finishAssistant)
            Page.HOME -> HomeView(this, {
                if (live) SkydiveForeground.active?.end() else startVoice()
            }) { show(Page.SETTINGS) }
            Page.SETTINGS -> settingsPage()
            Page.TALKS -> talksPage()
        }
        // Halo can open the list of recent apps, and the picture there would show a talk.
        setRecentsScreenshotEnabled(next != Page.TALKS)
        pages.addView(screen, MATCH_PARENT, MATCH_PARENT)
        if (intro != null) {
            intro.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            screen.setBackgroundColor(Color.BLACK)
            screen.translationX = intro.width.toFloat()
            screen.animate().translationX(0f).setDuration(300).setInterpolator(DecelerateInterpolator())
                .withEndAction { pages.removeView(intro) }.start()
        }
        container.scrollTo(0, 0)
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back)
        if (next != Page.WELCOME && next != Page.HOME)
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        refresh()
    }

    private fun goBack() {
        when (page) {
            Page.USER -> when {
                (current as? UserView)?.close() == true -> Unit
                firstSetup || needsUser && !user.loggedIn -> show(Page.WELCOME)
                else -> afterUser()
            }
            Page.PROVIDERS -> show(if (firstSetup) Page.WELCOME else Page.SETTINGS)
            Page.SIGN_IN -> {
                // Also during the first setup, when nothing counts yet.
                endSignIn()
                openProviders()
            }
            Page.SERVER, Page.VOICE_SERVER, Page.OWN_VOICE -> openProviders()
            Page.ACCESS -> {
                if (accessStep != AccessStep.INTRO && controlsEnabled) return finishSetup()
                when (accessStep) {
                    AccessStep.RETRY -> showAccessGuide()
                    AccessStep.GUIDE -> {
                        accessStep = AccessStep.INTRO
                        show(Page.ACCESS, rebuild = true)
                    }
                    AccessStep.INTRO -> if (pendingStart) skip() else openProviders()
                }
            }
            Page.ASSISTANT -> finishAssistant()
            Page.SETTINGS -> show(Page.HOME)
            Page.TALKS -> if (openTalk == null) show(Page.SETTINGS) else showTalks(null)
            else -> Unit
        }
    }

    private fun refresh() {
        // Halo can use this app during a session, so nothing private stays open when one starts.
        if (live && !wasLive) dialog?.dismiss()
        wasLive = live
        if (page == Page.ASSISTANT && live) return finishAssistant()
        if (page == Page.ASSISTANT && isAssistant && awaitingAssistant) return meetHalo()
        if (!HaloUser.working) { waiting?.dismiss(); waiting = null }
        else if (waiting == null) {
            dialog?.dismiss()
            waiting = AlertDialog.Builder(this).setMessage(R.string.user_wait).setCancelable(false).show()
        }
        // Also when the login ended on a screen that is gone.
        if (page == Page.USER && !live && !UserView.busy && !HaloUser.working && user.settled) return afterUser()
        // Halo could change these itself, and the form can hold a key. It would also see the talks.
        if (live && page in setOf(Page.USER, Page.PROVIDERS, Page.SERVER, Page.VOICE_SERVER, Page.OWN_VOICE, Page.TALKS)) return show(Page.HOME)
        if (page == Page.SIGN_IN && awaitingLogin && login.signedIn) {
            awaitingLogin = false
            return advance()
        }
        if ((page == Page.ACCESS || page == Page.HOME) && needsLogin && !live) {
            pendingStart = false
            controlsWait.deadline = 0L
            return show(Page.SIGN_IN)
        }
        if (page == Page.ACCESS && (accessStep != AccessStep.INTRO || pendingStart) && controlsEnabled) return finishSetup()
        when (val view = current) {
            is SetupView -> if (page == Page.SIGN_IN) {
                val title = "I'm powered by ChatGPT"
                if (finishingLogin) view.show(title, sharing(), "Finishing sign-in…", busy = true)
                else if (signing) view.show(title, "Finish sign-in in your browser, then return here.",
                    if (browserUrl == null) "Opening sign-in…" else "Continue sign-in", busy = browserUrl == null)
                else view.show(title,
                    signInError ?: sharing(),
                    if (login.signedIn) "Continue" else "Sign in with ChatGPT")
            } else if (page == Page.ASSISTANT) {
                if (isAssistant) view.show(getString(R.string.assistant_done_title), getString(R.string.assistant_done_help),
                    getString(R.string.talk_to_halo), canSkip = true)
                else {
                    awaitingAssistant = true
                    view.show(getString(R.string.assistant_title),
                        TextUtils.expandTemplate(getText(R.string.assistant_help), getString(R.string.app_name)),
                        getString(R.string.open_assistant_settings), canSkip = true)
                    view.showClip(R.drawable.assistant_clip, R.string.assistant_clip)
                }
            } else {
                val title = "I can use any app you ask me to"
                val controls = getString(R.string.controls_name)
                if (controlsEnabled) view.show(title, "You can turn off $controls in Accessibility at any time.", "Continue")
                else if (accessStep != AccessStep.INTRO)
                    view.showAccessHelp(accessStep == AccessStep.RETRY, ::openAppInfo, ::showAccessGuide, accessGuide)
                else {
                    val stock = accessGuide == AccessGuide.ANDROID
                    val detail = getString(R.string.enable_controls, controls)
                    view.show(title, if (stock) detail + "\n" + getString(R.string.access_expected) else detail,
                        "Enable app access", canSkip = true)
                    if (stock) view.showSteps(1)
                }
            }
            is SettingsPage -> view.update()
            is UserView -> view.update()
            is ProvidersView -> view.update()
            is HomeView -> {
                if (awaitingLogin && !live) {
                    if (signing) return view.showAccount(finishingLogin, browserUrl != null, ::signIn)
                    message = signInError.orEmpty()
                    awaitingLogin = false
                }
                if (controlsWait.deadline != 0L && visible.value === this) {
                    main.removeCallbacks(reconnectTimeout)
                    when (controlsWait.advance(SystemClock.uptimeMillis(), connected, controlsEnabled)) {
                        ControlsWait.Result.ENABLE -> return show(Page.ACCESS)
                        ControlsWait.Result.WAIT -> main.postAtTime(reconnectTimeout, controlsWait.deadline)
                        ControlsWait.Result.READY -> requestVoicePermissions()
                        ControlsWait.Result.TIMEOUT -> {
                            pendingStart = false
                            message = getString(R.string.controls_timeout)
                        }
                        ControlsWait.Result.IDLE -> Unit
                    }
                }
                val notice = notice(message, live, user.ended, HaloUser.outcome)
                if (!widgetStart && !live && !pendingStart && message.isEmpty() && notice == null && visible.value === this) {
                    offerWidget = offerWidget || StartWidget.takeOffer(this, setup)
                }
                val status = if (controlsWait.deadline != 0L) getString(R.string.controls_wait) else notice?.let(::getString) ?: message
                view.show(live, pendingStart, status, if (offerWidget) ::addWidget else null)
            }
        }
    }

    private fun openSignIn(uri: Uri): Boolean {
        val browser = CustomTabsClient.getPackageName(this, null)
        if (browser != null && CustomTabsClient.isAuthTabSupported(this, browser)) {
            val tab = AuthTabIntent.Builder().build()
            tab.intent.setPackage(browser)
            try {
                tab.launch(authTab, uri, ChatLogin.RETURN_SCHEME)
                return true
            } catch (_: ActivityNotFoundException) {
                // The browser may have changed since the capability check.
            }
        }
        startActivity(Intent(Intent.ACTION_VIEW, uri))
        return false
    }

    private fun signIn() {
        val switching = page == Page.HOME
        if (!switching && login.signedIn) return advance()
        awaitingLogin = true
        if (signing) {
            dropped = false
            try {
                browserUrl?.let { openSignIn(it) }
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, "A web browser is required.", Toast.LENGTH_LONG).show()
            }
            return
        }
        signing = true
        dropped = false
        signInError = null
        refresh()
        val auth = login
        val app = applicationContext
        val service = Intent(app, SignInService::class.java)
        fun finishCallback() {
            if (cancelCallback == null) return
            cancelCallback = null
            browserUrl = null
            app.stopService(service)
        }
        loginScope.launch {
            val failure = runCatching {
                auth.login(switching = switching, openBrowser = { uri, cancel ->
                    withContext(Dispatchers.Main) {
                        val activity = awaitActivity()
                        if (dropped) throw ChatLogin.Denied()
                        activity.startForegroundService(service)
                        cancelCallback = cancel
                        browserUrl = uri
                        activity.openSignIn(uri)
                    }
                }, awaitReturn = {
                    withContext(Dispatchers.Main) {
                        finishCallback()
                        finishingLogin = true
                        visible.value?.refresh()
                        awaitActivity()
                        Unit
                    }
                })
            }.exceptionOrNull()
            withContext(Dispatchers.Main) {
                finishCallback()
                // They went back while OpenAI was still answering, and were not signed in before.
                if (failure == null && dropped && !switching) auth.signOut()
                signing = false
                finishingLogin = false
                signInError = when (failure) {
                    null -> null
                    is ActivityNotFoundException -> "A web browser is required."
                    // Halo ended it itself, so there is nothing to try again.
                    is ChatLogin.Denied -> if (dropped) null else "Sign-in didn’t complete. Try again."
                    is UnknownHostException -> "Couldn’t reach OpenAI. Check your connection and try again."
                    is TimeoutCancellationException, is java.net.SocketTimeoutException -> "Sign-in timed out. Try again."
                    is ChatLogin.ExchangeFailed -> "OpenAI couldn’t complete sign-in (HTTP ${failure.status}). Try again."
                    else -> "Sign-in didn’t finish. Check your browser and try again."
                }
                if (failure != null) android.util.Log.w("Joyride", "Sign-in failed: " + failure.javaClass.simpleName)
                visible.value?.refresh()
            }
        }
    }

    private fun showAccessGuide() {
        accessStep = AccessStep.GUIDE
        refresh()
    }

    private fun openAppInfo() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            accessStep = AccessStep.RETRY
            if (accessGuide == AccessGuide.ANDROID)
                Toast.makeText(this, R.string.access_info_hint, Toast.LENGTH_LONG).show()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Touch and hold Halo, then tap App info.", Toast.LENGTH_LONG).show()
        }
    }

    private fun enableAccess() {
        if (controlsEnabled) return finishSetup()
        try {
            // Stock Settings scrolls to and highlights this preference. Other Settings apps can ignore it.
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", controls.flattenToString()))
            accessStep = AccessStep.GUIDE
            val hint = if (accessGuide == AccessGuide.ANDROID) R.string.controls_hint else R.string.galaxy_hint
            Toast.makeText(this, getString(hint, getString(R.string.controls_name)),
                Toast.LENGTH_LONG).show()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "Open Accessibility in Android Settings.", Toast.LENGTH_LONG).show()
        }
    }

    private fun skip() {
        // Someone who only wanted to start goes back to Home.
        val starting = pendingStart
        pendingStart = false
        finishSetup(offer = !starting)
    }

    private fun finishSetup(offer: Boolean = true) {
        accessStep = AccessStep.INTRO
        setup.edit().putBoolean("finished", true).apply()
        // From now on only a pick changes it, also when setup runs again.
        talk = look.talk
        val resumeStart = pendingStart
        pendingStart = false
        show(if (offer && !resumeStart && offerAssistant) Page.ASSISTANT else Page.HOME)
        if (resumeStart) startVoice(nextTalk)
    }

    /** Android lets only the user choose the assistant, so this opens the page where they can. */
    private fun openAssistantSettings() {
        for (action in listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) try {
            return startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            // Try the wider page next.
        }
        Toast.makeText(this, R.string.manual_assistant, Toast.LENGTH_LONG).show()
    }

    /** The first session starts by itself, and its greeting says what to try. */
    private fun meetHalo() {
        setup.edit().putBoolean("first_call", true).apply()
        finishAssistant()
        startVoice()
    }

    private fun finishAssistant() {
        setup.edit().putBoolean("asked_assistant", true).apply()
        show(Page.HOME)
    }

    private fun addWidget() {
        offerWidget = false
        refresh()
        if (!StartWidget.requestPin(this, setup)) {
            dialog = AlertDialog.Builder(this).setTitle(R.string.add_widget).setMessage(R.string.manual_widget)
                .setPositiveButton(android.R.string.ok, null).show()
        }
    }

    private fun addTile() {
        val manager = getSystemService(StatusBarManager::class.java)
        if (manager == null) {
            Toast.makeText(this, R.string.manual_tile, Toast.LENGTH_LONG).show()
            return
        }
        manager.requestAddTileService(
            ComponentName(this, StartTile::class.java),
            getString(R.string.app_name),
            Icon.createWithResource(this, R.drawable.notification_cursor),
            mainExecutor
        ) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Unit
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    Toast.makeText(this, R.string.tile_already_added, Toast.LENGTH_SHORT).show()
                else -> Toast.makeText(this, R.string.manual_tile, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun editMemory() {
        fun field(hint: Int, text: String, lines: Int) = EditText(this).apply {
            setHint(hint)
            contentDescription = getString(hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                (if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
            minLines = lines
            gravity = Gravity.TOP or Gravity.START
            setText(text)
        }
        val called = memory.name
        val name = field(R.string.memory_name, called, 1)
        val before = memory.notes
        val notes = field(R.string.memory_notes, before.joinToString("\n"), 5)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(name)
            addView(notes)
        }
        dialog = AlertDialog.Builder(this).setTitle(R.string.memory).setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                // A sync can have brought one while this was open.
                if (name.text.toString() != called) memory.name = name.text.toString()
                val lines = Memory.merge(before, notes.text.lines().map(Memory::clean).filter { it.isNotEmpty() }, memory.notes)
                var skipped = false
                memory.notes = lines.fold(emptyList()) { all, line -> Memory.remember(all, line) ?: all.also { skipped = true } }
                if (skipped) Toast.makeText(this, R.string.memory_trimmed, Toast.LENGTH_LONG).show()
                refresh()
            }.show()
    }

    private fun showWorkflows() {
        val all = Skills(this).all()
        dialog = AlertDialog.Builder(this).setTitle(R.string.workflows).apply {
            if (all.isEmpty()) setMessage(R.string.no_workflows)
            else setItems(all.map { if (it.workflow) it.title else getString(R.string.skill, it.title) }.toTypedArray()) { _, index -> editWorkflow(all[index]) }
        }.setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.add) { _, _ -> editWorkflow(null) }.show()
    }

    /** The steps can also be a whole SKILL.md from somewhere else. */
    private fun editWorkflow(old: Skill?) {
        fun field(hint: Int, text: String, lines: Int) = EditText(this).apply {
            setHint(hint)
            contentDescription = getString(hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
            minLines = lines
            gravity = Gravity.TOP or Gravity.START
            setText(text)
        }
        val title = field(R.string.workflow_title, old?.title.orEmpty(), 1)
        val steps = field(R.string.workflow_steps, old?.steps.orEmpty(), 6)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(title)
            addView(steps)
        }
        val shown = AlertDialog.Builder(this).setTitle(R.string.workflow).setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.save, null).apply {
                if (old != null) setNeutralButton(R.string.delete) { _, _ ->
                    dialog = AlertDialog.Builder(context).setMessage(getString(R.string.delete_workflow, old.title))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.delete) { _, _ ->
                            if (!Skills(context).delete(old)) Toast.makeText(context, R.string.workflow_not_deleted, Toast.LENGTH_LONG).show()
                            refresh()
                        }.show()
                }
            }.show()
        dialog = shown
        // Set here so a mistake keeps the dialog and its text open.
        shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val text = steps.text.toString().trim()
            val found = Skill.parse(text)
            val called = title.text.toString().ifBlank { found?.title.orEmpty() }
            if (text.startsWith("---") && found == null || !Skills(this).save(called, found?.description ?: old?.description.orEmpty(), found?.steps ?: text, old, found?.workflow ?: old?.workflow ?: true))
                return@setOnClickListener Toast.makeText(this, R.string.workflow_invalid, Toast.LENGTH_LONG).show()
            shown.dismiss()
            refresh()
        }
    }

    /** The list of talks, or the one with this ID. */
    private fun showTalks(one: Long?) {
        openTalk = one
        show(Page.TALKS, rebuild = true)
    }

    private fun talksPage() = TalksView(this, openTalk, look, getString(if (look.talk == Provider.CHATGPT) R.string.chatgpt else R.string.your_server), ::showTalks, ::askDeleteTalks, ::openSource, ::talkIn, { (current as? TalksView)?.let(::readTalks) }, ::write, ::goBack).also(::readTalks)

    /** Typing needs no session. The answer comes into the talk, also when the user left the app meanwhile. */
    private fun write(text: String) {
        val view = current as? TalksView ?: return
        val one = openTalk
        val talks = Talks.of(this)
        loginScope.launch {
            val talk = runCatching { if (one == null) talks.begin(text).get() else one.takeIf { talks.add(it, text, you = true).get() } }.getOrNull()
            if (talk != null) TaskRun.add(applicationContext, talk, text, typed = true)
            withContext(Dispatchers.Main) {
                if (current !== view) return@withContext
                if (talk == null) return@withContext view.problem(R.string.not_sent)
                view.written()
                if (one == null) showTalks(talk) else readTalks(view)
            }
        }
    }

    private fun talkIn(talk: Long) {
        show(Page.HOME)
        startVoice(talk)
    }

    private fun readTalks(view: TalksView) {
        val one = openTalk
        val talks = Talks.of(this)
        // The files are read on the thread of the talks, and this only waits for it.
        fun <T> later(work: java.util.concurrent.Future<T>, done: (T) -> Unit) = loginScope.launch {
            val found = runCatching { work.get() }
            // The user can have left the page, and a session can have closed it.
            withContext(Dispatchers.Main) { if (current === view) found.onSuccess(done).onFailure { view.problem(R.string.talks_unreadable) } }
        }
        val words = view.query
        // An older search can end after a newer one.
        if (one == null) later(talks.list(words)) { if (view.query == words) view.list(it) } else later(talks.one(one)) { if (it == null) showTalks(null) else view.talk(it, TaskRun.tasks(this).works(it.id)) }
    }

    /** [one] is null for all of them. */
    private fun askDeleteTalks(one: Long?, question: String) {
        dialog = AlertDialog.Builder(this).setMessage(question)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (one == null) R.string.delete_all else R.string.delete) { _, _ ->
                val work = Talks.of(this).run { if (one == null) deleteAll() else delete(one) }
                // Its tasks go with it.
                TaskRun.tasks(this).delete(one)
                loginScope.launch {
                    val gone = runCatching { work.get() }.getOrDefault(false)
                    // A rotation can have put another activity in the place of this one.
                    withContext(Dispatchers.Main) { (visible.value ?: this@MainActivity).deleted(one, gone) }
                }
            }.show()
    }

    private fun deleted(one: Long?, gone: Boolean) {
        val problem = if (one == null) R.string.talks_not_deleted else R.string.talk_not_deleted
        val view = current as? TalksView
        if (isDestroyed || view == null) {
            if (!gone) Toast.makeText(applicationContext, problem, Toast.LENGTH_LONG).show()
        } else if (gone) showTalks(if (openTalk == one) null else openTalk)
        else {
            // What could not be deleted is still there, so the page stays, and shows what is left.
            view.problem(problem)
            readTalks(view)
        }
    }

    /** Only after a tap, and only a web page. */
    private fun openSource(url: String) {
        if (Talks.site(url) == null) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "A web browser is required.", Toast.LENGTH_LONG).show()
        }
    }

    /** They logged in, or don't want to now. */
    private fun afterUser() {
        val asked = setup.getBoolean("asked_user", false)
        setup.edit().putBoolean("asked_user", true).apply()
        UserView.reset()
        user.seen()
        // The phone can have been cleared since these were read.
        if (!finished) { brain = look.brain; voice = look.voice; talk = look.picked }
        HaloUser.syncSoon(this)
        show(when {
            firstSetup -> if (chosen && !replaying) Page.ACCESS else Page.PROVIDERS
            asked -> Page.SETTINGS
            else -> Page.HOME
        })
    }

    /** Nothing personal is left on the phone, so setup starts again with the login. */
    internal fun afterLeaving() {
        message = ""
        UserView.reset()
        replaying = false
        brain = look.brain
        voice = look.voice
        talk = look.picked
        endSignIn()
        show(Page.USER)
    }
    internal fun confirmUser() = show(Page.USER)
    /** One dialog at a time. Halo must never press one of these, and it can come after a session has started. */
    internal fun show(next: AlertDialog) {
        dialog?.dismiss()
        if (live) next.dismiss() else dialog = next
    }

    private fun openProviders() {
        // During the first setup nothing counts yet, so what was picked stays.
        if (!firstSetup) {
            brain = look.brain
            voice = look.voice
            talk = look.talk
            dropSignIn()
        }
        choosing = !firstSetup
        // Changing the other choice must not ask again who reads aloud.
        voiceSettled = !firstSetup && look.voice == Provider.SELF
        show(Page.PROVIDERS)
    }

    /** A sign-in that is still open in the browser would keep Halo from starting, also when nothing needs it any more. */
    private fun dropSignIn() { if (!look.chatGpt) endSignIn() }
    private fun endSignIn() {
        awaitingLogin = false
        signInError = null
        // It can still be on its way to the browser.
        dropped = signing
        cancelCallback?.invoke()
    }

    /** Goes to the next thing that the three choices need. Once nothing is missing, they count. */
    private fun advance() {
        if (live) return
        show(when (missing(voiceSettled).firstOrNull()) {
            Choice.Need.SIGN_IN -> Page.SIGN_IN
            Choice.Need.SERVER -> Page.SERVER
            Choice.Need.VOICE -> Page.VOICE_SERVER
            Choice.Need.OWN_VOICE -> Page.OWN_VOICE
            null -> {
                look.brain = brain
                look.voice = voice
                look.talk = choice.talk
                setup.edit().putBoolean("providers", true).apply()
                dropSignIn()
                if (choosing && !firstSetup) Page.PROVIDERS else Page.ACCESS
            }
        })
        refresh()
    }

    private fun missing(voiceSettled: Boolean) =
        choice.missing(login.signedIn, ServerSettings(this).ready, voiceSettled || ServerSettings(this, ServerSettings.SPEECH).ready, ownVoice.ready)

    private fun connections(): List<Connection> {
        val server = ServerSettings(this)
        val speech = ServerSettings(this, ServerSettings.SPEECH)
        return buildList {
            if (choice.server) add(Connection(R.string.your_server, server.model, if (server.ready) R.string.ready else R.string.not_set_up) { show(Page.SERVER) })
            if (voice == Provider.SELF) add(Connection(R.string.voice_server, if (speech.enabled) speech.voice else getString(R.string.phone_reads),
                if (speech.enabled) R.string.ready else R.string.off) { show(Page.VOICE_SERVER) })
            // Also with another voice, so the user can still remove the files or stop the download.
            if (voice == Provider.PHONE || ownVoice.state().first != PhoneVoice.State.MISSING) add(Connection(R.string.own_voice_title, "", if (ownVoice.ready) R.string.ready else R.string.not_set_up) { show(Page.OWN_VOICE) })
            if (choice.chatGpt) add(Connection(R.string.chatgpt, "", if (login.signedIn) R.string.signed_in else R.string.not_signed_in))
        }
    }

    private fun providersNote(): String {
        // Someone who is signed in already can change who gets the screen with one tap, so it says who gets what.
        val shared = listOfNotNull(sharing(Provider.SELF, R.string.your_server).ifEmpty { null },
            sharing().ifEmpty { null },
            getString(if (ServerSettings(this, ServerSettings.SPEECH).enabled) R.string.self_voice_note else R.string.phone_voice_note).takeIf { voice == Provider.SELF },
            getString(R.string.own_voice_note).takeIf { voice == Provider.PHONE })
            .joinToString("\n\n")
        if (!firstSetup) return shared
        val steps = missing(voiceSettled = false).map { getString(it.step) }
        return listOf(if (steps.isEmpty()) "" else getString(R.string.next_steps, steps.joinToString(", ")), shared).filter(String::isNotEmpty).joinToString("\n\n")
    }

    /** What [who] gets with these choices. [name] is what the text calls it. */
    private fun sharing(who: Provider = Provider.CHATGPT, name: Int = R.string.chatgpt) = choice.shares(who).joinToString(" ") { getString(it, getString(name)) }

    private val ownVoice by lazy { PhoneVoice(this) }
    private fun checkOwnVoice() {
        loginScope.launch {
            ownVoice.check()
            withContext(Dispatchers.Main) { (visible.value?.current as? OwnVoiceView)?.update() }
        }
    }

    private fun serverPage(speech: Boolean): ServerView {
        val answers = ServerSettings(this)
        val server = if (speech) ServerSettings(this, ServerSettings.SPEECH) else answers
        // One server often does both, so its address and key are offered for the voice too.
        fun key(address: String, typed: String) = server.keyFor(address, typed).ifEmpty { answers.keyFor(address, typed) }
        return ServerView(this, speech, ServerForm(server.address.ifEmpty { answers.address }, "", server.model, server.voice), server.hasKey,
            if (speech) getString(R.string.voice_server_notice) else sharing(Provider.SELF, R.string.this_server), list = { form, done ->
            val address = ServerSettings.clean(form.address)
            if (address == null) done(Result.failure(IllegalArgumentException(getString(R.string.server_https))))
            else loginScope.launch {
                val found = runCatching { ServerSettings.models(address, key(address, form.key)) }
                withContext(Dispatchers.Main) { done(found.recoverCatching { throw java.io.IOException(if (it.message?.startsWith("HTTP ") == true) it.message else getString(R.string.no_answer)) }) }
            }
        }, save = save@{ form ->
            val address = ServerSettings.clean(form.address)
            if (address == null || form.model.isEmpty() || speech && form.voice.isEmpty()) return@save Toast.makeText(this,
                if (speech) R.string.voice_server_invalid else R.string.server_invalid, Toast.LENGTH_LONG).show()
            val had = server.hasKey
            server.save(address, form.model, form.key.ifEmpty { if (server.keyFor(address, "").isEmpty()) answers.keyFor(address, "").ifEmpty { null } else null }, form.voice)
            if (had && !server.hasKey) Toast.makeText(this, R.string.server_key_removed, Toast.LENGTH_LONG).show()
            if (speech) server.enabled = true
            voiceSettled = voiceSettled || speech
            advance()
        }, usePhone = {
            server.enabled = false
            voiceSettled = true
            advance()
        }, back = ::goBack)
    }

    private fun askWatch() {
        val on = WristService.on(this)
        dialog = AlertDialog.Builder(this).setTitle(R.string.watch).setMessage(R.string.watch_help).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (on) R.string.turn_off else R.string.turn_on) { _, _ ->
                // A session can have begun meanwhile, and then this could be Halo's own touch.
                if (live) stopFirst() else WristService.turn(this, !on)
                refresh()
            }.show()
    }

    private fun askReset() {
        dialog = AlertDialog.Builder(this).setTitle(R.string.reset)
            .setMessage(getString(R.string.reset_help) + if (user.available) " " + getString(R.string.reset_user) else "")
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.reset_erase) { _, _ ->
                // Android erases the data, takes back the permissions and closes the app.
                getSystemService(ActivityManager::class.java)!!.clearApplicationUserData()
            }
            .setPositiveButton(R.string.reset_setup) { _, _ ->
                setup.edit().remove("asked_assistant").apply()
                show(Page.WELCOME)
            }.show()
    }

    private fun missingPermissions() = PhoneActions.PERMISSIONS
        .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()

    private fun <E : Enum<E>> choose(title: Int, options: List<E>, now: E, use: (E) -> Unit) {
        dialog = AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(options.map { it.label }.toTypedArray(), options.indexOf(now)) { shown, index ->
                use(options[index])
                shown.dismiss()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun launchers() = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.ResolveInfoFlags.of(0))
        .map { it.activityInfo.packageName }.toSet() - packageName

    private var readingApps = false
    /** Reading every name takes a moment, so it is not done on the main thread. */
    private fun chooseSendApps() {
        // A second list would open later with the older choice.
        if (readingApps) return
        readingApps = true
        val chosen = look.sendApps
        loginScope.launch {
            val apps = launchers().mapNotNull { id -> runCatching { id to packageManager.getApplicationLabel(packageManager.getApplicationInfo(id, 0)).toString() }.getOrNull() }
                .sortedWith(compareBy({ it.first !in chosen }, { it.second.lowercase() }))
                // Two apps can have the same name.
                .let { all -> all.map { (id, name) -> id to if (all.count { it.second == name } > 1) "$name ($id)" else name } }
            withContext(Dispatchers.Main) { readingApps = false; if (!isDestroyed && page == Page.SETTINGS && !live && dialog?.isShowing != true) chooseSendApps(chosen, apps) }
        }
    }

    private fun chooseSendApps(chosen: Set<String>, apps: List<Pair<String, String>>) {
        val on = BooleanArray(apps.size) { apps[it].first in chosen }
        dialog = AlertDialog.Builder(this).setTitle(R.string.send_apps)
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), on) { _, i, now -> on[i] = now }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                // A session can have begun meanwhile, and then this could be Halo's own touch.
                if (live) stopFirst()
                else look.sendApps = chosen - apps.map { it.first }.toSet() + apps.filterIndexed { i, _ -> on[i] }.map { it.first }
            }.show()
    }

    private fun stopFirst() = Toast.makeText(this, R.string.stop_first, Toast.LENGTH_LONG).show()

    private fun copySession() = Diary.lastSession(this) { text ->
        if (isDestroyed || isFinishing || page != Page.SETTINGS || !hasWindowFocus()) return@lastSession
        if (live) return@lastSession stopFirst()
        if (text.isNullOrEmpty()) {
            Toast.makeText(this, if (text == null) R.string.log_failed else R.string.log_empty, Toast.LENGTH_LONG).show()
        } else runCatching {
            val clip = ClipData.newPlainText(getString(R.string.copy_log), text)
            clip.description.extras = android.os.PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
            getSystemService(ClipboardManager::class.java)!!.setPrimaryClip(clip)
        }.onFailure { Toast.makeText(this, R.string.log_failed, Toast.LENGTH_LONG).show() }
    }

    private fun settingsPage(): SettingsPage {
        val voices = VoiceSettings(this)
        fun microphone() = SkydiveForeground.active?.muted
        return SettingsPage(this, packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(), listOf(
            R.string.settings_session to listOf(
                Setting(R.string.microphone, { getString(if (microphone() == true) R.string.muted else R.string.on) }, shown = { microphone() != null }) {
                    // Locking the row would lock the user out too, because it exists only during a session.
                    if (SkydiveForeground.active?.touching == true) Toast.makeText(this, R.string.halo_tapping, Toast.LENGTH_LONG).show()
                    else microphone()?.let { SkydiveForeground.active?.setMicrophoneMuted(!it) }
                    refresh()
                }),
            R.string.settings_you to listOf(
                Setting(R.string.halo_user, {
                    when {
                        !user.loggedIn -> getString(R.string.user_not_logged_in)
                        user.deleting -> getString(R.string.user_unfinished)
                        user.foreign -> getString(R.string.user_foreign)
                        !user.confirmed -> getString(R.string.user_unconfirmed)
                        // It would be in the next picture.
                        live -> getString(R.string.user_logged_in)
                        HaloUser.outcome == CloudCopy.Outcome.TOO_LONG -> getString(R.string.user_too_long)
                        else -> user.email
                    }
                }, personal = true, shown = { user.available }) {
                    if (user.loggedIn && !user.foreign) UserMenu.open(this, user) else show(Page.USER)
                }),
            R.string.voice to listOf(
                Setting(R.string.phone_voice, { getString(if (voices.voice(voices.language) == null) R.string.automatic else R.string.chosen) }, shown = { look.voice != Provider.CHATGPT }) {
                    // Dismissing the dialog also closes its speech engine.
                    dialog = VoicePicker.show(this)
                },
                Setting(R.string.setting_speed, { look.speed.label }, shown = { look.voice != Provider.CHATGPT }) { choose(R.string.setting_speed, Speed.entries, look.speed) { look.speed = it } }),
            R.string.settings_look to listOf(
                Setting(R.string.setting_pointer, { look.pointer.label }) { choose(R.string.setting_pointer, Pointer.entries, look.pointer) { look.pointer = it } },
                Setting(R.string.setting_glow, { look.glow.label }) { choose(R.string.setting_glow, Glow.entries, look.glow) { look.glow = it } },
                Setting(R.string.setting_button, { look.closeButton.label }) {
                    choose(R.string.setting_button, CloseButton.entries, look.closeButton) { look.closeButton = it }
                }),
            R.string.settings_answers to listOf(
                Setting(R.string.providers, { setOf(look.brain, look.voice, look.talk).joinToString(" + ") { it.label } }, personal = true) {
                    openProviders()
                },
                // Halo asks before it saves one of these two, so it must not write one here by itself.
                Setting(R.string.memory, { memory.notes.size.let { if (it == 0) getString(R.string.empty) else resources.getQuantityString(R.plurals.notes, it, it) } }, personal = true) {
                    editMemory()
                },
                Setting(R.string.workflows, { Skills(this).all().size.let { if (it == 0) getString(R.string.none) else it.toString() } }, personal = true) {
                    showWorkflows()
                },
                // A page can ask Halo to look here, or to delete something.
                Setting(R.string.talks, { getString(if (look.keepTalks) R.string.on else R.string.off) }, personal = true) { showTalks(null) }),
            R.string.settings_phone to listOf(
                Setting(R.string.phone_access, { getString(if (missingPermissions().isEmpty()) R.string.allowed else R.string.not_allowed) }, personal = true) {
                    if (missingPermissions().isEmpty()) openAppSettings() else requestPermissions(missingPermissions(), PHONE)
                },
                Setting(R.string.send_apps, { launchers().count { it in look.sendApps }.let { if (it == 0) getString(R.string.none) else resources.getQuantityString(R.plurals.apps, it, it) } }, personal = true) {
                    chooseSendApps()
                },
                Setting(R.string.default_assistant, { getString(if (isAssistant) R.string.app_name else R.string.not_set_up) }, personal = true) {
                    if (isAssistant) openAssistantSettings() else show(Page.ASSISTANT)
                },
                Setting(R.string.watch, { getString(if (WristService.on(this)) R.string.on else R.string.off) }, personal = true, shown = { WristService.available(this) }) { askWatch() },
                Setting(R.string.add_widget) { addWidget() },
                Setting(R.string.add_tile) { addTile() },
                Setting(R.string.copy_log, personal = true) { copySession() }),
            R.string.settings_account to listOf(
                Setting(R.string.switch_account, personal = true, shown = { login.signedIn }) {
                    show(Page.HOME)
                    signIn()
                },
                Setting(R.string.sign_out, personal = true, shown = { login.signedIn }) {
                    awaitingLogin = false
                    login.signOut()
                    message = ""
                    if (!needsLogin) return@Setting refresh()
                    setup.edit().remove("finished").remove("providers").apply()
                    openProviders()
                },
                Setting(R.string.reset, personal = true) { askReset() })
        ), { live }, ::stopFirst, ::goBack).also { page -> look.watch(page, page::update) }
    }

    private fun openAppSettings() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    /** In the [talk] with this ID, or null for the one that was used last. */
    private fun startVoice(talk: Long? = null) {
        if (page != Page.HOME || signing || live || pendingStart || HaloUser.working) return
        offerWidget = false
        message = ""
        if (!chosen) return show(Page.PROVIDERS)
        if (needsLogin) return show(Page.SIGN_IN)
        nextTalk = talk
        // The user can have removed it, or an update of Halo can need other files.
        if (look.voice == Provider.PHONE && !ownVoice.ready) {
            openProviders()
            return advance()
        }
        pendingStart = true
        controlsWait.begin(SystemClock.uptimeMillis())
        refresh()
    }

    private fun requestVoicePermissions() {
        val microphone = Manifest.permission.RECORD_AUDIO
        // Ask for calls, texts and calendar only once. The menu can ask again.
        val extra = if (setup.getBoolean("asked_phone", false)) emptyArray() else missingPermissions()
        // Without this one, Android hides that a session is running. It came later than the others, so it is counted alone.
        val shown = if (setup.getBoolean("asked_notifications", false)) emptyArray() else arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        val wanted = (arrayOf(microphone) + shown).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray() + extra
        setup.edit().putBoolean("asked_phone", true).putBoolean("asked_notifications", true).apply()
        if (wanted.isEmpty()) share() else requestPermissions(wanted, MICROPHONE)
    }

    private fun share() {
        if (SkydiveWindows.instance?.canCapture == true) return begin()
        pendingStart = false
        message = getString(R.string.needs_screenshots)
        refresh()
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, names, grants)
        // Android stops asking after two refusals. Only its settings can allow it then.
        if (code == PHONE && missingPermissions().any { !shouldShowRequestPermissionRationale(it) })
            openAppSettings()
        if (code != MICROPHONE || !pendingStart) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) share()
        else {
            pendingStart = false
            message = "Allow microphone access to start a voice session."
            refresh()
        }
    }

    private fun begin() {
        pendingStart = false
        // Starting again clears the phone first.
        if (user.unfinished) return recreate()
        if (!needsLogin && !live && !HaloUser.working) {
            if (!connected) message = getString(R.string.controls_timeout)
            else startForegroundService(Intent(this, SkydiveForeground::class.java).apply { nextTalk?.let { putExtra(SkydiveForeground.TALK, it) } })
            nextTalk = null
        }
        refresh()
    }

    // Only the private widget alias may request Start. Recents and ordinary launches just open the UI.
    private fun isWidgetStart(source: Intent) = source.component?.className == "$packageName.WidgetStart" &&
        source.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        widgetStart = isWidgetStart(intent)
        openFrom(intent)
    }

    /** A notification about a task opens its talk. */
    private fun openFrom(source: Intent) {
        val talk = source.getLongExtra(SkydiveForeground.TALK, 0)
        if (talk == 0L || live || page != Page.HOME && page != Page.TALKS && page != Page.SETTINGS) return
        source.removeExtra(SkydiveForeground.TALK)
        showTalks(talk)
    }

    override fun onResume() {
        super.onResume()
        visible.value = this
        refresh()
        // An answer can have come meanwhile.
        if (openTalk != null) (current as? TalksView)?.let(::readTalks)
        HaloUser.syncSoon(this)
        HaloUser.pickerGone()
        if (widgetStart) {
            widgetStart = false
            // Setup must not swallow a shortcut. Start asks for anything that is still missing.
            if (page == Page.ASSISTANT && isAssistant && !live && !pendingStart && !needsLogin) {
                // The page just asked the user to try this, so say what it promised.
                meetHalo()
            } else if (page != Page.HOME && !pendingStart && !needsLogin && (page != Page.USER || finished && !user.foreign && !UserView.busy)) {
                accessStep = AccessStep.INTRO
                show(Page.HOME)
            }
            if (page == Page.HOME && !live && !pendingStart) {
                dialog?.dismiss()
                startVoice()
            }
        }
    }

    override fun onPause() {
        main.removeCallbacks(reconnectTimeout)
        offerWidget = false
        visible.compareAndSet(this, null)
        // Such as a new note or another pointer.
        HaloUser.syncSoon(this)
        super.onPause()
    }

    override fun onDestroy() {
        dialog?.dismiss()
        waiting?.dismiss()
        super.onDestroy()
    }

    companion object {
        internal fun isServiceEnabled(resolver: ContentResolver, service: ComponentName): Boolean {
            val enabled = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            return enabled?.split(':')?.any { ComponentName.unflattenFromString(it) == service } == true
        }

        private const val MICROPHONE = 1
        private const val PHONE = 3
        private val visible = MutableStateFlow<MainActivity?>(null)
        /** Shows what came into this [talk]. False when the user isn't looking at it. Main thread. */
        fun arrived(talk: Long): Boolean {
            val a = visible.value?.takeIf { it.openTalk == talk } ?: return false
            a.readTalks(a.current as? TalksView ?: return false)
            return true
        }
        private val loginScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineName("ChatGPT sign-in"))
        private const val RETURN_TIMEOUT_MS = 180_000L
        private suspend fun awaitActivity() = withTimeout(RETURN_TIMEOUT_MS) { visible.filterNotNull().first() }

        private var finishingLogin = false
        private var signing = false
        private var browserUrl: Uri? = null
        private var cancelCallback: (() -> Unit)? = null
        private var signInError: String? = null
        private var dropped = false
        private var message = ""

        internal val inFront get() = visible.value != null

        /** At once, or when Halo is in front again. */
        internal fun whenVisible(run: (MainActivity) -> Unit) { HaloUser.scope.launch { run(visible.filterNotNull().first()) } }

        fun update(text: String? = null) {
            if (text != null) message = text
            visible.value?.refresh()
        }
    }
}
