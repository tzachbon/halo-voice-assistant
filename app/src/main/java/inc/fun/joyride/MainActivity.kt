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
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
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

class MainActivity : ComponentActivity() {
    // Only the state-checked loopback request can authenticate the user.
    private val authTab = AuthTabIntent.registerActivityResultLauncher(this) { result ->
        if (result.resultCode == AuthTabIntent.RESULT_CANCELED) cancelCallback?.invoke()
    }
    private enum class Page { WELCOME, SIGN_IN, ACCESS, ASSISTANT, HOME, SETTINGS }
    private val login by lazy { ChatLogin(applicationContext) }
    private val memory by lazy { Memory(this) }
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
    private var accessDenied = false
    // Only OpenAI voice needs Skydive access.
    private val blocked get() = accessDenied && !ServerSettings(this).enabled
    // The user was asked to choose the assistant. Halo starts when they come back with it chosen.
    private var awaitingAssistant = false
    private var widgetStart = false
    private var openModel = false
    private var offerWidget = false
    private var pendingStart = false
    private var dialog: AlertDialog? = null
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
        awaitingLogin = state?.getBoolean("awaitingLogin") ?: signing
        accessStep = state?.getString("accessStep")?.let(AccessStep::valueOf) ?: AccessStep.INTRO
        pendingStart = state?.getBoolean("pendingStart") == true
        controlsWait.deadline = state?.getLong("controlsDeadline") ?: 0L
        accessDenied = state?.getBoolean("accessDenied") == true
        awaitingAssistant = state?.getBoolean("awaitingAssistant") == true
        widgetStart = state?.getBoolean("widgetStart") ?: isWidgetStart(intent)
        openModel = state == null && wantsModel(intent)
        val saved = state?.getString("page")?.let(Page::valueOf)
        show(when {
            live -> if (saved == Page.SETTINGS) saved else Page.HOME
            saved != null -> saved
            !setup.getBoolean("welcomed", false) -> Page.WELCOME
            !login.signedIn -> Page.SIGN_IN
            !setup.getBoolean("finished", false) -> Page.ACCESS
            // People who finished setup before this step existed see it once.
            !widgetStart && !isAssistant && offerAssistant -> Page.ASSISTANT
            else -> Page.HOME
        })
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("page", page.name)
        out.putBoolean("awaitingLogin", awaitingLogin)
        out.putString("accessStep", accessStep.name)
        out.putBoolean("accessDenied", accessDenied)
        out.putBoolean("awaitingAssistant", awaitingAssistant)
        out.putBoolean("widgetStart", widgetStart)
        out.putBoolean("pendingStart", pendingStart)
        out.putLong("controlsDeadline", controlsWait.deadline)
    }

    private fun show(next: Page, rebuild: Boolean = false) {
        if (::page.isInitialized && page == next && !rebuild) return
        offerWidget = false
        if (next != Page.ASSISTANT) awaitingAssistant = false
        page = next
        val intro = (current as? WelcomeView)?.takeIf {
            next == Page.SIGN_IN && it.width > 0 && ValueAnimator.areAnimatorsEnabled()
        }
        if (intro == null) pages.removeAllViews()
        val screen = when (next) {
            Page.WELCOME -> WelcomeView(this, memory.name) {
                setup.edit().putBoolean("welcomed", true).apply()
                show(Page.SIGN_IN)
            }
            Page.SIGN_IN -> SetupView(this, false, ::goBack, ::signIn) {}
            Page.ACCESS -> SetupView(this, true, ::goBack, ::enableAccess, ::skip)
            Page.ASSISTANT -> SetupView(this, true, ::finishAssistant, {
                if (isAssistant) meetHalo() else openAssistantSettings()
            }, ::finishAssistant)
            Page.HOME -> HomeView(this, {
                if (live) SkydiveForeground.active?.end() else startVoice()
            }) { show(Page.SETTINGS) }
            Page.SETTINGS -> settingsPage()
        }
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
        if (next == Page.SIGN_IN || next == Page.ACCESS || next == Page.ASSISTANT || next == Page.SETTINGS)
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        refresh()
    }

    private fun goBack() {
        when (page) {
            Page.SIGN_IN -> show(Page.WELCOME)
            Page.ACCESS -> {
                if (accessStep != AccessStep.INTRO && controlsEnabled) return finishSetup()
                when (accessStep) {
                    AccessStep.RETRY -> showAccessGuide()
                    AccessStep.GUIDE -> {
                        accessStep = AccessStep.INTRO
                        show(Page.ACCESS, rebuild = true)
                    }
                    AccessStep.INTRO -> if (pendingStart) skip() else show(Page.SIGN_IN)
                }
            }
            Page.ASSISTANT -> finishAssistant()
            Page.SETTINGS -> show(Page.HOME)
            else -> Unit
        }
    }

    private fun refresh() {
        // Halo can use this app during a session, so nothing private stays open when one starts.
        if (live && !wasLive) dialog?.dismiss()
        wasLive = live
        if (page == Page.ASSISTANT && live) return finishAssistant()
        if (page == Page.ASSISTANT && isAssistant && awaitingAssistant) return meetHalo()
        if (page == Page.HOME && denialPending && !live) {
            denialPending = false
            accessDenied = true
            widgetStart = false
            pendingStart = false
            controlsWait.deadline = 0L
            awaitingLogin = false
            signInError = null
            offerWidget = false
        }
        if (page == Page.SIGN_IN && awaitingLogin && login.signedIn) {
            awaitingLogin = false
            return show(Page.ACCESS)
        }
        if ((page == Page.ACCESS || page == Page.HOME) && !login.signedIn && !live) {
            pendingStart = false
            controlsWait.deadline = 0L
            return show(Page.SIGN_IN)
        }
        if (page == Page.ACCESS && (accessStep != AccessStep.INTRO || pendingStart) && controlsEnabled) return finishSetup()
        when (val view = current) {
            is SetupView -> if (page == Page.SIGN_IN) {
                val title = "I'm powered by ChatGPT"
                if (finishingLogin) view.show(title, getString(R.string.sharing_notice), "Finishing sign-in…", busy = true)
                else if (signing) view.show(title, "Finish sign-in in your browser, then return here.",
                    if (browserUrl == null) "Opening sign-in…" else "Continue sign-in", busy = browserUrl == null)
                else view.show(title,
                    signInError ?: getString(R.string.sharing_notice),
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
            is HomeView -> {
                if ((blocked || awaitingLogin) && !live) {
                    if (signing || (blocked && (!awaitingLogin || signInError != null))) {
                        return view.showAccount(signing, finishingLogin, browserUrl != null, signInError, ::signIn)
                    }
                    message = signInError.orEmpty()
                    awaitingLogin = false
                    if (signInError == null || !ServerSettings(this).enabled) accessDenied = false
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
                if (!widgetStart && !live && !pendingStart && message.isEmpty() && visible.value === this) {
                    offerWidget = offerWidget || StartWidget.takeOffer(this, setup)
                }
                val status = if (controlsWait.deadline != 0L) getString(R.string.controls_wait) else message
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
        if (!switching && login.signedIn) return show(Page.ACCESS)
        awaitingLogin = true
        if (signing) {
            try {
                browserUrl?.let { openSignIn(it) }
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, "A web browser is required.", Toast.LENGTH_LONG).show()
            }
            return
        }
        signing = true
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
                signing = false
                finishingLogin = false
                signInError = when (failure) {
                    null -> null
                    is ActivityNotFoundException -> "A web browser is required."
                    is ChatLogin.Denied -> "Sign-in didn’t complete. Try again."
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
        val resumeStart = pendingStart
        pendingStart = false
        show(if (offer && !resumeStart && offerAssistant) Page.ASSISTANT else Page.HOME)
        if (resumeStart) startVoice()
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
        val name = field(R.string.memory_name, memory.name, 1)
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
                memory.name = name.text.toString()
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
                        .setPositiveButton(R.string.delete) { _, _ -> Skills(context).delete(old); refresh() }.show()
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

    // ponytail: one plain dialog until this has proved fast enough to keep.
    /** The form for one of the user's own servers. Saving it also starts using it. [speech] is the one that reads aloud. */
    private fun editServer(speech: Boolean = false) {
        val server = ServerSettings(this, if (speech) ServerSettings.SPEECH else ServerSettings.ANSWERS)
        fun field(hint: Int, text: String, type: Int) = EditText(this).apply {
            setHint(hint)
            contentDescription = getString(hint)
            inputType = InputType.TYPE_CLASS_TEXT or type
            setText(text)
        }
        val address = field(R.string.server_address, server.address, InputType.TYPE_TEXT_VARIATION_URI)
        val model = field(R.string.server_model, server.model, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val voice = field(R.string.server_voice, server.voice, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val key = field(if (server.hasKey) R.string.server_key_saved else if (speech) R.string.server_key_optional else R.string.server_key, "",
            InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(TextView(context).apply { setText(if (speech) R.string.voice_server_notice else R.string.server_notice) })
            for (view in listOfNotNull(address, model, voice.takeIf { speech }, key)) addView(view)
        }
        val shown = AlertDialog.Builder(this).setTitle(if (speech) R.string.voice_server else R.string.model_server)
            .setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.server_save, null).show()
        dialog = shown
        // Set here so a mistake keeps the dialog and its text open.
        shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val clean = ServerSettings.clean(address.text.toString())
            if (clean == null || model.text.isBlank() || speech && voice.text.isBlank()) return@setOnClickListener Toast.makeText(this,
                if (speech) R.string.voice_server_invalid else R.string.server_invalid, Toast.LENGTH_LONG).show()
            val had = server.hasKey
            server.save(clean, model.text.toString(), key.text.toString().trim().ifEmpty { null }, voice.text.toString())
            if (had && !server.hasKey) Toast.makeText(this, R.string.server_key_removed, Toast.LENGTH_LONG).show()
            server.enabled = true
            shown.dismiss()
            refresh()
        }
    }

    private fun askReset() {
        dialog = AlertDialog.Builder(this).setTitle(R.string.reset).setMessage(R.string.reset_help)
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

    private fun stopFirst() = Toast.makeText(this, R.string.stop_first, Toast.LENGTH_LONG).show()

    private fun settingsPage(): SettingsPage {
        val look = Look(this)
        val server = ServerSettings(this)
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
            R.string.voice to listOf(
                Setting(R.string.voice, { getString(if (voices.voice(voices.language) == null) R.string.automatic else R.string.chosen) }) {
                    // Dismissing the dialog also closes its speech engine.
                    dialog = VoicePicker.show(this)
                },
                Setting(R.string.english_voice, { look.englishVoice.label }) {
                    choose(R.string.english_voice, EnglishVoice.entries, look.englishVoice) {
                        look.englishVoice = it
                        if (look.englishVoice != it) if (live) stopFirst() else editServer(speech = true)
                    }
                },
                Setting(R.string.voice_server, { getString(if (ServerSettings(this, ServerSettings.SPEECH).model.isEmpty()) R.string.not_set_up else R.string.ready) }, personal = true) {
                    editServer(speech = true)
                },
                Setting(R.string.setting_speed, { look.speed.label }) { choose(R.string.setting_speed, Speed.entries, look.speed) { look.speed = it } }),
            R.string.settings_look to listOf(
                Setting(R.string.setting_pointer, { look.pointer.label }) { choose(R.string.setting_pointer, Pointer.entries, look.pointer) { look.pointer = it } },
                Setting(R.string.setting_glow, { look.glow.label }) { choose(R.string.setting_glow, Glow.entries, look.glow) { look.glow = it } },
                Setting(R.string.setting_button, { look.closeButton.label }) {
                    choose(R.string.setting_button, CloseButton.entries, look.closeButton) { look.closeButton = it }
                }),
            R.string.settings_answers to listOf(
                Setting(R.string.model, { look.source.label }) {
                    choose(R.string.setting_model, Source.entries, look.source) {
                        look.source = it
                        // It stays off until it has an address and a model.
                        if (look.source != it) if (live) stopFirst() else editServer()
                    }
                },
                Setting(R.string.model_server, { getString(if (server.model.isEmpty()) R.string.not_set_up else R.string.ready) }, personal = true) { editServer() },
                Setting(R.string.memory, { memory.notes.size.let { if (it == 0) getString(R.string.empty) else resources.getQuantityString(R.plurals.notes, it, it) } }) {
                    editMemory()
                },
                // Halo asks before it saves one, so it must not write one here by itself.
                Setting(R.string.workflows, { Skills(this).all().size.let { if (it == 0) getString(R.string.none) else it.toString() } }, personal = true) {
                    showWorkflows()
                }),
            R.string.settings_phone to listOf(
                Setting(R.string.phone_access, { getString(if (missingPermissions().isEmpty()) R.string.allowed else R.string.not_allowed) }, personal = true) {
                    if (missingPermissions().isEmpty()) openAppSettings() else requestPermissions(missingPermissions(), PHONE)
                },
                Setting(R.string.default_assistant, { getString(if (isAssistant) R.string.app_name else R.string.not_set_up) }, personal = true) {
                    if (isAssistant) openAssistantSettings() else show(Page.ASSISTANT)
                },
                Setting(R.string.add_widget) { addWidget() },
                Setting(R.string.add_tile) { addTile() }),
            R.string.settings_account to listOf(
                Setting(R.string.switch_account, personal = true) {
                    show(Page.HOME)
                    signIn()
                },
                Setting(R.string.sign_out, personal = true) {
                    accessDenied = false
                    awaitingLogin = false
                    login.signOut()
                    setup.edit().remove("finished").apply()
                    message = ""
                    show(Page.SIGN_IN)
                },
                Setting(R.string.reset, personal = true) { askReset() })
        ), { live }, ::stopFirst, ::goBack).also { page -> look.watch(page, page::update) }
    }

    private fun openAppSettings() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    private fun startVoice() {
        if (page != Page.HOME || blocked || signing || live || pendingStart) return
        offerWidget = false
        message = ""
        if (!login.signedIn) return show(Page.SIGN_IN)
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
        if (SkydiveWindows.instance?.canCapture == true) return begin(null)
        if (ServerSettings(this).enabled) {
            // Android's screen sharing only feeds OpenAI voice.
            pendingStart = false
            message = getString(R.string.server_needs_screenshots)
            return refresh()
        }
        val manager = getSystemService(MediaProjectionManager::class.java)!!
        val prompt = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        startActivityForResult(prompt, SCREEN)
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

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code != SCREEN || !pendingStart) return
        if (result == RESULT_OK && data != null) return begin(data)
        pendingStart = false
        refresh()
    }

    private fun begin(projection: Intent?) {
        pendingStart = false
        if (login.signedIn && !live) {
            if (!connected) message = getString(R.string.controls_timeout)
            else startForegroundService(Intent(this, SkydiveForeground::class.java)
                .putExtra("projection", projection).putExtra("task", ""))
        }
        refresh()
    }

    // Only the private widget alias may request Start. Recents and ordinary launches just open the UI.
    private fun isWidgetStart(source: Intent) = source.component?.className == "$packageName.WidgetStart" &&
        source.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

    private fun wantsModel(source: Intent) = source.getBooleanExtra(MODEL, false) &&
        source.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        widgetStart = isWidgetStart(intent)
        openModel = wantsModel(intent)
    }

    override fun onResume() {
        super.onResume()
        visible.value = this
        refresh()
        if (openModel) {
            openModel = false
            dialog?.dismiss()
            if ((page == Page.HOME || page == Page.SETTINGS) && !live) editServer()
        }
        if (widgetStart) {
            widgetStart = false
            // Setup must not swallow a shortcut. Start asks for anything that is still missing.
            if (page == Page.ASSISTANT && isAssistant && !live && !pendingStart && login.signedIn) {
                // The page just asked the user to try this, so say what it promised.
                meetHalo()
            } else if (page != Page.HOME && !pendingStart && login.signedIn) {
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
        super.onPause()
    }

    override fun onDestroy() {
        dialog?.dismiss()
        super.onDestroy()
    }

    companion object {
        internal fun isServiceEnabled(resolver: ContentResolver, service: ComponentName): Boolean {
            val enabled = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            return enabled?.split(':')?.any { ComponentName.unflattenFromString(it) == service } == true
        }

        /** Opens the server form. */
        internal const val MODEL = "model"
        private const val MICROPHONE = 1
        private const val SCREEN = 2
        private const val PHONE = 3
        private val visible = MutableStateFlow<MainActivity?>(null)
        private val loginScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineName("ChatGPT sign-in"))
        private const val RETURN_TIMEOUT_MS = 180_000L
        private suspend fun awaitActivity() = withTimeout(RETURN_TIMEOUT_MS) { visible.filterNotNull().first() }

        private var finishingLogin = false
        private var signing = false
        private var browserUrl: Uri? = null
        private var cancelCallback: (() -> Unit)? = null
        private var signInError: String? = null
        private var message = ""
        private var denialPending = false

        internal fun skydiveDenied() {
            denialPending = true
            update("")
        }

        fun update(text: String? = null) {
            if (text != null) message = text
            visible.value?.refresh()
        }
    }
}
