package inc.`fun`.joyride

import inc.`fun`.joyride.skydive.ServerChat
import inc.`fun`.joyride.skydive.Role
import inc.`fun`.joyride.skydive.Outside
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.CharacterStyle
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.Button
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.skydive.Provider
import inc.`fun`.joyride.skydive.Look
import inc.`fun`.joyride.skydive.Said
import inc.`fun`.joyride.art.HomeView
import inc.`fun`.joyride.art.Setting
import inc.`fun`.joyride.art.SettingsPage
import inc.`fun`.joyride.art.GalaxyGuideView
import inc.`fun`.joyride.art.SetupView
import inc.`fun`.joyride.art.TalksView
import inc.`fun`.joyride.art.WelcomeView
import inc.`fun`.joyride.art.dp
import inc.`fun`.joyride.skydive.SkydiveWindows
import java.util.Locale
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test

class SetupTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val setup = context.getSharedPreferences("setup", Context.MODE_PRIVATE)
    private val account = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val choices = context.getSharedPreferences("look", Context.MODE_PRIVATE)

    // Simulate only the presence of an account. No browser, network, access grant or projection.
    private fun withSetup(welcomed: Boolean, signedIn: Boolean, finished: Boolean = false, body: () -> Unit) {
        assumeFalse(account.contains("session"))
        val saved = setup.all
        val talk = choices.getString("talk", null)
        try {
            choices.edit().remove("talk").commit()
            setup.edit().putBoolean("welcomed", welcomed).putBoolean("finished", finished).putBoolean("providers", signedIn)
                .putBoolean("asked_assistant", true).putBoolean("asked_user", true).commit()
            if (signedIn) account.edit().putString("session", "test-only").commit()
            body()
        } finally {
            choices.edit().putString("talk", talk).commit()
            if (account.getString("session", null) == "test-only") account.edit().remove("session").commit()
            val editor = setup.edit()
            for (key in listOf("welcomed", "finished", "providers", "widget_offer", "asked_assistant", "asked_user", "needs_user", "first_call")) {
                editor.remove(key)
                (saved[key] as? Boolean)?.let { editor.putBoolean(key, it) }
            }
            editor.commit()
        }
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
        }
    }

    private fun MainActivity.controls() = window.decorView.descendants().filter { it.isShown }
    private fun MainActivity.button(name: String) = controls().filterIsInstance<Button>().single { it.text == name }
    private fun ActivityScenario<MainActivity>.awaitText(text: String) {
        val deadline = SystemClock.uptimeMillis() + 4000
        while (SystemClock.uptimeMillis() < deadline) {
            var found = false
            onActivity { a -> found = a.controls().filterIsInstance<TextView>().any { it.text.toString() == text } }
            if (found) return
            SystemClock.sleep(40)
        }
        fail("Never saw $text")
    }

    @Test fun bottomButtonsAndCaptionBaselinesMatchAcrossPages() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val width = context.dp(412)
            val height = context.dp(860)
            fun ViewGroup.footer(label: String): Rect {
                measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                layout(0, 0, width, height)
                val view = descendants().filterIsInstance<TextView>().single { it.text.toString() == label }
                val lastBaseline = view.baseline + view.layout.getLineBaseline(view.lineCount - 1) -
                    view.layout.getLineBaseline(0)
                return Rect(0, lastBaseline, view.width, view.height).also { offsetDescendantRectToMyCoords(view, it) }
            }
            val welcome = WelcomeView(context, "Alex") {}
            val signIn = SetupView(context, false, {}, {}, {}).apply { show("ChatGPT", "", "Sign in with ChatGPT") }
            val access = SetupView(context, true, {}, {}, {}).apply { show("Apps", "", "Enable app access", true) }
            val next = welcome.footer("Next")
            assertEquals(height - context.dp(24), next.bottom)
            assertEquals(next, signIn.footer("Sign in with ChatGPT"))
            assertEquals(next, access.footer("Skip for now"))
        }
    }

    @Test fun galaxyGuideKeepsSettingsAndRetryActionsDistinct() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            for (profile in AccessGuide.entries.filter { it != AccessGuide.ANDROID }) {
                val config = Configuration(context.resources.configuration).apply { setLocale(Locale.KOREA) }
                val korean = context.createConfigurationContext(config)
                val taps = mutableListOf<String>()
                val view = SetupView(korean, true, {}, { taps.add("access") }, { taps.add("skip") })
                fun press(label: String) {
                    val button = view.descendants().filterIsInstance<Button>().single { it.text == label }
                    assertEquals(View.VISIBLE, button.visibility)
                    assertTrue(button.performClick())
                }
                fun help(retry: Boolean) = view.showAccessHelp(retry, { taps.add("info") }, { taps.add("guide") }, profile)
                view.show("I can use any app you ask me to", "", "Enable app access", canSkip = true)
                assertTrue(view.descendants().none { it is GalaxyGuideView })
                press("Skip for now")
                press("Enable app access")
                help(false)
                val animation = view.descendants().filterIsInstance<GalaxyGuideView>().single()
                help(false)
                assertSame(animation, view.descendants().filterIsInstance<GalaxyGuideView>().single())
                press("Open Accessibility")
                press("Open App info")
                help(true)
                assertTrue(view.descendants().none { it is GalaxyGuideView })
                assertTrue(view.descendants().filterIsInstance<TextView>().any { "Scroll to Installed apps" in it.text })
                press("Open Accessibility")
                press("Still blocked?")
                help(false)
                press("Open App info")
                assertEquals(1, view.descendants().count { it is GalaxyGuideView })
                assertEquals(listOf("skip", "access", "access", "info", "access", "guide", "info"), taps)
            }
        }
    }

    @Test fun stockGuideMarksTheCurrentStepAndItsButtonDoesIt() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val taps = mutableListOf<String>()
            val view = SetupView(context, true, {}, { taps.add("access") }, { taps.add("skip") })
            val words = context.resources.getStringArray(R.array.access_steps).toList()
            fun rows() = view.descendants().filterIsInstance<TextView>()
                .filter { it.text.toString() in words && (it.parent as View).visibility == View.VISIBLE }.toList()
            fun press(label: String) {
                val button = view.descendants().filterIsInstance<Button>().single { it.text == label }
                assertEquals(View.VISIBLE, button.visibility)
                assertTrue(button.performClick())
            }
            fun check(step: Int) {
                assertEquals(words, rows().map { it.text.toString() })
                assertEquals(listOf(step), rows().indices.filter { rows()[it].stateDescription != null }.map { it + 1 })
            }
            fun help(retry: Boolean) = view.showAccessHelp(retry, { taps.add("info") }, { taps.add("guide") })
            view.show("Apps", "", "Enable app access", canSkip = true)
            assertTrue(rows().isEmpty())
            view.showSteps(1)
            check(1)
            press("Skip for now")
            press("Enable app access")
            help(false)
            check(2)
            assertEquals(1, view.descendants().count { it is GalaxyGuideView })
            press("Open App info")
            press("Do step 1 again")
            help(true)
            check(4)
            assertTrue(view.descendants().none { it is GalaxyGuideView })
            press("Open Accessibility")
            press("Still blocked?")
            view.show("Apps", "", "Continue")
            assertTrue(rows().isEmpty())
            assertEquals(listOf("skip", "access", "info", "access", "access", "guide"), taps)
        }
    }

    @Test fun settingsCreditLinksOnlyFunIncToItsProfile() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            var opened: Intent? = null
            val host = object : ContextWrapper(context) {
                override fun startActivity(intent: Intent) { opened = intent }
            }
            val credit = SettingsPage(host, "1", emptyList(), { false }, {}) {}.descendants().filterIsInstance<TextView>()
                .single { it.text.toString() == "Based on Joyride by fun.inc\nNot affiliated with OpenAI" }
            val text = credit.text as Spanned
            val link = credit.urls.single()
            assertEquals("fun.inc", text.toString().substring(text.getSpanStart(link), text.getSpanEnd(link)))
            assertTrue(credit.movementMethod is LinkMovementMethod)
            link.onClick(credit)
            assertEquals(Intent.ACTION_VIEW, opened?.action)
            assertEquals("https://x.com/fundotinc", opened?.dataString)
        }
    }

    /** Halo can tap this page during a session, but not the rows that are only for the user. */
    @Test fun personalSettingsAreLockedDuringASession() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            var live = false
            val taps = mutableListOf<String>()
            val page = SettingsPage(context, "1", listOf(R.string.settings_account to listOf(
                Setting(R.string.sign_out, personal = true) { taps.add("sign out") },
                Setting(R.string.setting_glow) { taps.add("glow") })), { live }, { taps.add("locked") }) {}
            fun tapAll() = page.descendants().filter { it is LinearLayout && it.hasOnClickListeners() }.toList().forEach { it.performClick() }
            tapAll()
            live = true
            page.update()
            tapAll()
            assertEquals(listOf("sign out", "glow", "locked", "glow"), taps)
        }
    }

    @Test fun theRowsOnlyForTheUserAreMarked() = withSetup(true, true, true) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val settings = context.getString(R.string.settings)
            scenario.awaitText(settings)
            scenario.onActivity { a -> a.controls().filterIsInstance<TextView>().single { it.text.toString() == settings }.performClick() }
            scenario.awaitText(context.getString(R.string.sign_out))
            scenario.onActivity { a ->
                val page = a.window.decorView.descendants().filterIsInstance<SettingsPage>().single()
                assertEquals(setOf(R.string.halo_user, R.string.providers, R.string.memory, R.string.workflows, R.string.talks, R.string.phone_access, R.string.send_apps, R.string.default_assistant, R.string.watch,
                    R.string.copy_log, R.string.switch_account, R.string.sign_out, R.string.reset),
                    page.groups.flatMap { it.second }.filter { it.personal }.map { it.title }.toSet())
            }
        }
    }

    /** A new Halo asks who you are and offers no way around it. */
    @Test fun aNewSetupStartsWithTheLogin() = withSetup(false, false) {
        assumeTrue(HaloUser(context).available)
        setup.edit().remove("asked_user").remove("needs_user").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText("Next")
            scenario.onActivity { it.button("Next").performClick() }
            scenario.awaitText(context.getString(R.string.user_title))
            picture("user-first")
            scenario.onActivity { a -> assertTrue(a.controls().filterIsInstance<Button>().none { it.text == context.getString(R.string.user_later) }) }
            scenario.onActivity { it.button(context.getString(R.string.user_email)).performClick() }
            scenario.awaitText(context.getString(R.string.user_log_in))
            picture("user-email")
            scenario.onActivity { it.button(context.getString(R.string.user_log_in)).performClick() }
            scenario.awaitText(context.getString(R.string.user_error_fields))
        }
    }

    /** A build without the login never mentions it: not at the start, and not in Settings. */
    @Test fun aBuildWithoutTheLoginLeavesItOut() = withSetup(false, false) {
        assumeFalse(HaloUser(context).available)
        setup.edit().remove("asked_user").remove("needs_user").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText("Next")
            scenario.onActivity { it.button("Next").performClick() }
            scenario.awaitText(context.getString(R.string.providers_first))
            picture("no-login-providers")
        }
        setup.edit().putBoolean("finished", true).putBoolean("providers", true).commit()
        account.edit().putString("session", "test-only").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val settings = context.getString(R.string.settings)
            scenario.awaitText(settings)
            scenario.onActivity { a -> a.controls().filterIsInstance<TextView>().single { it.text.toString() == settings }.performClick() }
            scenario.awaitText(context.getString(R.string.providers))
            scenario.onActivity { a -> assertTrue(a.controls().filterIsInstance<TextView>().none { it.text.toString() == context.getString(R.string.halo_user) }) }
            picture("no-login-settings")
        }
        assertTrue("Firebase was started", com.google.firebase.FirebaseApp.getApps(context).isEmpty())
    }

    /** They signed out of ChatGPT before the update, which looks like a setup that was never finished. */
    @Test fun anUpdateAfterSigningOutLocksNobodyOut() = withSetup(true, false) {
        assumeTrue(HaloUser(context).available)
        setup.edit().remove("asked_user").remove("needs_user").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.user_title))
            scenario.onActivity { it.button(context.getString(R.string.user_later)).performClick() }
            scenario.awaitText(context.getString(R.string.providers_first))
        }
    }

    /** Android ended Halo in the middle of a log out. */
    @Test fun aStartFinishesClearingThePhone() = withSetup(true, false, true) {
        // Other tests leave a look behind. Anything else belongs to someone.
        val look = context.getSharedPreferences("look", Context.MODE_PRIVATE)
        val before = look.all
        look.edit().clear().commit()
        try {
            assumeTrue(PhoneCopy(context).run { bare && owner == null })
            Memory(context).run { name = "Dana"; notes = listOf("likes tea") }
            PhoneCopy(context).startLeaving()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.awaitText(context.getString(if (HaloUser(context).available) R.string.user_title else R.string.providers_first))
                assertTrue(PhoneCopy(context).run { bare && !leaving })
            }
            PhoneCopy(context).wipe()
        } finally { look.edit().apply { for ((key, value) in before) when (value) {
            is String -> putString(key, value)
            is Boolean -> putBoolean(key, value)
            is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
        } }.commit() }
    }

    /** Android's Back does what the arrow does, and turning the phone keeps the address. */
    @Test fun backClosesTheFormFirst() = withSetup(true, true, true) {
        assumeTrue(HaloUser(context).available)
        setup.edit().remove("asked_user").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.user_title))
            scenario.onActivity { it.button(context.getString(R.string.user_email)).performClick() }
            scenario.awaitText(context.getString(R.string.user_log_in))
            scenario.onActivity { a -> a.controls().filterIsInstance<EditText>().first().setText("dana@example.com") }
            scenario.recreate()
            scenario.awaitText(context.getString(R.string.user_log_in))
            scenario.onActivity { a -> assertEquals("dana@example.com", a.controls().filterIsInstance<EditText>().first().text.toString()) }
            InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            scenario.awaitText(context.getString(R.string.user_google))
            assertFalse("That was not a no", setup.getBoolean("asked_user", false))
            InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            scenario.awaitText(context.getString(R.string.settings))
            assertTrue(setup.getBoolean("asked_user", false))
        }
    }

    /** An update must never lock anyone out, and asks only once. */
    @Test fun anUpdateOffersTheLoginOnce() = withSetup(true, true, true) {
        assumeTrue(HaloUser(context).available)
        setup.edit().remove("asked_user").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.user_title))
            scenario.onActivity { it.button(context.getString(R.string.user_later)).performClick() }
            scenario.awaitText(context.getString(R.string.settings))
        }
        ActivityScenario.launch(MainActivity::class.java).use { it.awaitText(context.getString(R.string.settings)) }
        assertTrue(setup.getBoolean("finished", false) && account.contains("session"))
    }

    /** Runs [body] without any provider set up, and puts the user's own back. */
    private fun withoutProviders(body: () -> Unit) {
        assumeTrue(ServerSettings(context).model.isEmpty() && ServerSettings(context, ServerSettings.SPEECH).model.isEmpty())
        val look = context.getSharedPreferences("look", android.content.Context.MODE_PRIVATE)
        val voice = look.getString("voice", null)
        val talk = look.getString("talk", null)
        look.edit().remove("voice").remove("talk").commit()
        try { body() } finally {
            look.edit().apply { if (voice == null) remove("voice") else putString("voice", voice) }.putString("talk", talk).commit()
            for (name in listOf(ServerSettings.ANSWERS, ServerSettings.SPEECH)) ServerSettings(context, name).store.edit().clear().commit()
        }
    }
    private fun picture(name: String) {
        SystemClock.sleep(700)
        // Gradle names a folder and copies it to the computer after the tests, before it removes the app.
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { java.io.File(it) }?.takeIf { it.mkdirs(); it.canWrite() } ?: context.getExternalFilesDir("pictures")!!
        java.io.File(folder, "$name.png").outputStream().use {
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
    private fun ActivityScenario<MainActivity>.choose(name: Int, which: Provider) {
        onActivity { a -> a.controls().single { it.contentDescription?.startsWith(context.getString(name) + ":") == true }.performClick() }
        SystemClock.sleep(600)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            android.view.inspector.WindowInspector.getGlobalWindowViews().flatMap { it.descendants() }.filterIsInstance<android.widget.ListView>().last().let {
                val index = Provider.entries.indexOf(which)
                it.performItemClick(it.getChildAt(index), index, index.toLong())
            }
        }
        SystemClock.sleep(300)
    }

    /** Self-hosted for both asks for the server and never for ChatGPT, and going back keeps the old choice. */
    @Test fun selfHostedNeedsNoSignIn() = withSetup(true, false) { withoutProviders {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.providers_first))
            picture("providers-first")
            scenario.choose(R.string.brain, Provider.SELF)
            scenario.choose(R.string.voice, Provider.SELF)
            scenario.onActivity { it.button(context.getString(R.string.next_step)).performClick() }
            scenario.awaitText(context.getString(R.string.server_title))
            picture("providers-server")
            assertEquals(Provider.CHATGPT, Look(context).brain)
            scenario.onActivity { a ->
                fun type(hint: Int, text: String) = a.controls().filterIsInstance<EditText>().single { it.contentDescription == context.getString(hint) }.setText(text)
                type(R.string.server_address, "https://example.invalid/v1")
                type(R.string.server_model, "some-model")
                a.button(context.getString(R.string.server_save)).performClick()
            }
            scenario.awaitText(context.getString(R.string.voice_server_title))
            scenario.onActivity { it.button(context.getString(R.string.use_phone_voice)).performClick() }
            scenario.awaitText("I can use any app you ask me to")
            assertEquals(Provider.SELF to Provider.SELF, Look(context).run { brain to voice })
            assertFalse(Look(context).chatGpt)
        }
    } }

    private fun ActivityScenario<MainActivity>.press(text: String) = onActivity { a ->
        a.controls().filterIsInstance<TextView>().first { it.text.toString() == text }.let { text -> generateSequence<View>(text) { it.parent as? View }.first { it.hasOnClickListeners() } }.performClick()
    }
    private fun ActivityScenario<MainActivity>.back() = onActivity { a -> a.controls().single { it.contentDescription == "Back" }.performClick() }
    private fun ActivityScenario<MainActivity>.openProviders() {
        awaitText("Settings")
        press("Settings")
        awaitText(context.getString(R.string.providers))
        press(context.getString(R.string.providers))
        awaitText(context.getString(R.string.providers_who))
    }
    /** What the three lists show now. */
    private fun ActivityScenario<MainActivity>.shown(): List<Provider> {
        // A new page has a size only after its first layout.
        SystemClock.sleep(300)
        var all = emptyList<Provider>()
        onActivity { a -> all = listOf(R.string.brain, R.string.voice, R.string.talk).map { name ->
            val label = a.controls().filterIsInstance<Button>().single { it.contentDescription?.startsWith(context.getString(name) + ":") == true }
            assertTrue(label.height >= a.dp(52))
            Provider.entries.single { label.contentDescription == "${context.getString(name)}: ${it.title}" }
        } }
        return all
    }
    private fun ActivityScenario<MainActivity>.sees(text: String): Boolean {
        var found = false
        onActivity { a -> found = a.controls().filterIsInstance<TextView>().any { text in it.text } }
        return found
    }
    private fun ActivityScenario<MainActivity>.saveServer() = onActivity { a ->
        fun type(hint: Int, text: String) = a.controls().filterIsInstance<EditText>().single { it.contentDescription == context.getString(hint) }.setText(text)
        type(R.string.server_address, "https://example.invalid/v1")
        type(R.string.server_model, "some-model")
        a.button(context.getString(R.string.server_save)).performClick()
    }
    private val stored get() = Look(context).run { listOf(brain, voice, talk) }
    private fun store(brain: Provider, voice: Provider, talk: Provider?) {
        ServerSettings(context).save("https://example.invalid/v1", "some-model", null)
        setup.edit().putBoolean("providers", true).commit()
        Look(context).also { it.brain = brain; it.voice = voice; if (talk != null) it.talk = talk }
    }

    /** Setup names what is missing, asks for that and nothing else, and then all three count. ConversationTest has where the requests go. */
    @Test fun everyCombinationOfThreeAsksOnlyForWhatItNeeds() {
        // The voice on the phone would have to be downloaded first. ChoiceTest has all twelve.
        val all = Provider.entries - Provider.PHONE
        for (brain in all) for (voice in all) for (talk in all) withSetup(true, false) { withoutProviders {
            val names = "$brain $voice $talk"
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.awaitText(context.getString(R.string.providers_first))
                scenario.choose(R.string.brain, brain)
                scenario.choose(R.string.voice, voice)
                scenario.choose(R.string.talk, talk)
                assertEquals(names, listOf(brain, voice, talk), scenario.shown())
                val signIn = Provider.CHATGPT in listOf(brain, voice, talk)
                val server = Provider.SELF in listOf(brain, talk)
                val steps = listOfNotNull(R.string.step_sign_in.takeIf { signIn }, R.string.step_server.takeIf { server }, R.string.step_voice.takeIf { voice == Provider.SELF })
                assertTrue(names, scenario.sees(context.getString(R.string.next_steps, steps.joinToString(", ") { context.getString(it) })))
                scenario.press(context.getString(R.string.next_step))
                if (signIn) {
                    scenario.awaitText("Sign in with ChatGPT")
                    assertFalse(names, setup.getBoolean("providers", false))
                    // As if they came back from the browser.
                    account.edit().putString("session", "test-only").commit()
                    scenario.press("Sign in with ChatGPT")
                }
                if (server) {
                    scenario.awaitText(context.getString(R.string.server_title))
                    assertFalse(names, setup.getBoolean("providers", false))
                    assertEquals(names, brain == Provider.SELF, scenario.sees("sees your screen"))
                    scenario.saveServer()
                }
                if (voice == Provider.SELF) {
                    scenario.awaitText(context.getString(R.string.voice_server_title))
                    scenario.press(context.getString(R.string.use_phone_voice))
                }
                scenario.awaitText("I can use any app you ask me to")
                assertEquals(names, listOf(brain, voice, talk), stored)
                assertEquals(names, signIn, Look(context).chatGpt)
            }
        } }
    }

    /** They had two choices, so the third one is worked out, stored once, shown, and can be changed by itself. */
    @Test fun anUpdateSendsQuestionsToNobodyNew() {
        withSetup(true, true, true) { withoutProviders {
            store(Provider.SELF, Provider.CHATGPT, null)
            assertFalse(choices.contains("talk"))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.awaitText("Start")
                assertEquals("SELF", choices.getString("talk", null))
                scenario.openProviders()
                assertEquals(listOf(Provider.SELF, Provider.CHATGPT, Provider.SELF), scenario.shown())
                assertFalse(scenario.sees("ChatGPT answers your questions."))
                picture("providers-updated")
                scenario.choose(R.string.talk, Provider.CHATGPT)
                // Nothing else is asked again.
                assertTrue(scenario.sees(context.getString(R.string.providers_who)))
                assertEquals(listOf(Provider.SELF, Provider.CHATGPT, Provider.CHATGPT), stored)
                assertTrue(scenario.sees("ChatGPT answers your questions."))
            }
        } }
        // Someone who moved everything to their own server stays there, also when the other two change later.
        withSetup(true, false, true) { withoutProviders {
            store(Provider.SELF, Provider.SELF, null)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.awaitText("Start")
                assertEquals("SELF", choices.getString("talk", null))
                assertFalse(Look(context).chatGpt)
            }
            Look(context).run { voice = Provider.CHATGPT; brain = Provider.CHATGPT }
            assertEquals(Provider.SELF, Look(context).talk)
        } }
    }

    /** Android can rebuild the screen at any time. */
    @Test fun aRebuiltScreenKnowsWhetherTheConversationWasPicked() = withSetup(true, false) { withoutProviders {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.providers_first))
            scenario.choose(R.string.brain, Provider.SELF)
            assertEquals(listOf(Provider.SELF, Provider.CHATGPT, Provider.SELF), scenario.shown())
            scenario.recreate()
            scenario.awaitText(context.getString(R.string.providers_first))
            // Nobody touched it, so it is still whoever sees the screen.
            scenario.choose(R.string.brain, Provider.CHATGPT)
            assertEquals(List(3) { Provider.CHATGPT }, scenario.shown())
            scenario.choose(R.string.brain, Provider.SELF)
            scenario.choose(R.string.voice, Provider.SELF)
            assertEquals(List(3) { Provider.SELF }, scenario.shown())
            scenario.choose(R.string.talk, Provider.CHATGPT)
            scenario.recreate()
            scenario.awaitText(context.getString(R.string.providers_first))
            assertEquals(listOf(Provider.SELF, Provider.SELF, Provider.CHATGPT), scenario.shown())
            scenario.choose(R.string.talk, Provider.SELF)
            scenario.choose(R.string.brain, Provider.CHATGPT)
            assertEquals(listOf(Provider.CHATGPT, Provider.SELF, Provider.SELF), scenario.shown())
            assertFalse(choices.contains("talk"))
        }
    } }

    /** Setup ends and runs again on the same screen. By then the value counts as theirs. */
    @Test fun runningSetupAgainKeepsTheConversation() = withSetup(true, true) { withoutProviders {
        assumeFalse(SkydiveWindows.instance != null)
        setup.edit().remove("needs_user").commit()
        store(Provider.SELF, Provider.SELF, null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText("Skip for now")
            scenario.press("Skip for now")
            scenario.awaitText("Settings")
            scenario.press("Settings")
            scenario.awaitText("Reset Halo")
            scenario.press("Reset Halo")
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                WindowInspector.getGlobalWindowViews().flatMap { it.descendants() }.filterIsInstance<Button>()
                    .single { it.isShown && it.text.toString() == context.getString(R.string.reset_setup) }.performClick()
            }
            scenario.awaitText("Next")
            scenario.press("Next")
            // With the login, setup offers that first.
            if (HaloUser(context).available) {
                scenario.awaitText(context.getString(R.string.user_title))
                scenario.onActivity { it.button(context.getString(R.string.user_later)).performClick() }
            }
            scenario.awaitText(context.getString(R.string.providers_first))
            scenario.choose(R.string.brain, Provider.CHATGPT)
            assertEquals(listOf(Provider.CHATGPT, Provider.SELF, Provider.SELF), scenario.shown())
        }
    } }

    /** The app opens straight on the sign-in page, and signing in again changes no choice. */
    @Test fun aNewSignInLeavesASelfHostedConversationAlone() = withSetup(true, false, true) { withoutProviders {
        store(Provider.CHATGPT, Provider.CHATGPT, Provider.SELF)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText("Sign in with ChatGPT")
            assertFalse(scenario.sees("answers your questions"))
            account.edit().putString("session", "test-only").commit()
            scenario.press("Sign in with ChatGPT")
            scenario.awaitText("I can use any app you ask me to")
            assertEquals(listOf(Provider.CHATGPT, Provider.CHATGPT, Provider.SELF), stored)
        }
    } }

    /** Without a sign-in, someone whose questions go to ChatGPT is asked for it. With three self-hosted choices, nobody is. */
    @Test fun aMissingSignInMattersOnlyToChatGpt() = withSetup(true, false, true) { withoutProviders {
        store(Provider.SELF, Provider.SELF, Provider.CHATGPT)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText("Sign in with ChatGPT")
            assertTrue(scenario.sees("ChatGPT answers your questions."))
            scenario.back()
            scenario.awaitText(context.getString(R.string.providers_who))
            scenario.awaitText(context.getString(R.string.not_signed_in))
            // The way out that needs no account.
            scenario.choose(R.string.talk, Provider.SELF)
            assertEquals(listOf(Provider.SELF, Provider.SELF, Provider.SELF), stored)
            assertFalse(scenario.sees(context.getString(R.string.not_signed_in)))
        }
        ActivityScenario.launch(MainActivity::class.java).use { it.awaitText("Start") }
    } }

    @Test fun signingOutLeavesThreeSelfHostedChoicesAlone() = withSetup(true, true, true) { withoutProviders {
        store(Provider.SELF, Provider.SELF, Provider.SELF)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText("Settings")
            scenario.press("Settings")
            scenario.awaitText("Sign out")
            scenario.press("Sign out")
            assertFalse(account.contains("session"))
            assertTrue(setup.getBoolean("finished", false))
            scenario.back()
            scenario.awaitText("Start")
            assertEquals(listOf(Provider.SELF, Provider.SELF, Provider.SELF), stored)
        }
    } }

    @Test fun goingBackKeepsTheOldConversation() = withSetup(true, true, true) { withoutProviders {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.openProviders()
            scenario.choose(R.string.talk, Provider.SELF)
            scenario.awaitText(context.getString(R.string.server_title))
            assertEquals(Provider.CHATGPT, Look(context).talk)
            scenario.back()
            scenario.awaitText(context.getString(R.string.providers_who))
            assertEquals(List(3) { Provider.CHATGPT }, scenario.shown())
            assertEquals(List(3) { Provider.CHATGPT }, stored)
        }
    } }

    /** It is connected, and still nothing sends it the screen. */
    @Test fun aServerCanDoOnlyTheConversation() = withSetup(true, true, true) { withoutProviders {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.openProviders()
            scenario.choose(R.string.talk, Provider.SELF)
            scenario.awaitText(context.getString(R.string.server_title))
            assertTrue(scenario.sees("This server answers your questions."))
            assertFalse(scenario.sees("sees your screen"))
            scenario.saveServer()
            scenario.awaitText(context.getString(R.string.providers_who))
            scenario.awaitText(context.getString(R.string.ready))
            picture("providers-conversation")
            assertEquals(listOf(Provider.CHATGPT, Provider.CHATGPT, Provider.SELF), stored)
            assertEquals(true to false, ServerSettings(context).run { ready to enabled })
            assertTrue(scenario.sees("ChatGPT sees your screen"))
            assertTrue(scenario.sees("Your server answers your questions."))
        }
    } }

    @Test fun aChoiceCountsOnlyOnceItIsComplete() = withSetup(true, true, true) { withoutProviders {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun row(text: String) = scenario.onActivity { a ->
                a.controls().filterIsInstance<TextView>().first { it.text.toString() == text }.let { if (it.hasOnClickListeners()) it else it.parent as View }.performClick()
            }
            scenario.awaitText("Settings")
            row("Settings")
            scenario.awaitText(context.getString(R.string.providers))
            row(context.getString(R.string.providers))
            scenario.awaitText(context.getString(R.string.providers_who))
            picture("providers")
            scenario.choose(R.string.brain, Provider.SELF)
            scenario.awaitText(context.getString(R.string.server_title))
            scenario.onActivity { a -> a.controls().single { it.contentDescription == "Back" }.performClick() }
            scenario.awaitText(context.getString(R.string.providers_who))
            assertEquals(Provider.CHATGPT to Provider.CHATGPT, Look(context).run { brain to voice })
            ServerSettings(context).save("https://example.invalid/v1", "some-model", null)
            scenario.choose(R.string.brain, Provider.SELF)
            assertEquals(Provider.SELF to Provider.CHATGPT, Look(context).run { brain to voice })
            picture("providers-mixed")
        }
    } }

    /** The page of the voice on the phone, without its files. Nothing is downloaded. */
    @Test fun theVoiceOnThePhoneNeedsItsFiles() = withSetup(true, true, true) { withoutProviders {
        assumeTrue(PhoneVoice(context).state().first == PhoneVoice.State.MISSING)
        Look(context).voice = Provider.PHONE
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun row(text: String) = scenario.onActivity { a ->
                a.controls().filterIsInstance<TextView>().first { it.text.toString() == text }.let { if (it.hasOnClickListeners()) it else it.parent as View }.performClick()
            }
            scenario.awaitText("Settings")
            row("Settings")
            scenario.awaitText(context.getString(R.string.providers))
            row(context.getString(R.string.providers))
            scenario.awaitText(context.getString(R.string.providers_who))
            // Nothing here may say that a speech provider or ChatGPT gets the sound.
            scenario.awaitText(listOf(R.string.sharing_screen, R.string.sharing_talk_too).joinToString(" ") { context.getString(it, context.getString(R.string.chatgpt)) } + "\n\n" + context.getString(R.string.own_voice_note))
            picture("providers-own-voice")
            scenario.onActivity { a ->
                a.controls().filterIsInstance<TextView>().first { it.text.toString() == context.getString(R.string.own_voice_title) }.let { ((it.parent as View).parent as View).performClick() }
            }
            scenario.awaitText(context.getString(R.string.own_voice_notice))
            picture("own-voice")
            scenario.onActivity { a ->
                assertTrue(a.button(context.getString(R.string.own_voice_download)).isShown)
                assertTrue(a.controls().filterIsInstance<Button>().none { it.text == context.getString(R.string.own_voice_remove) })
                a.controls().single { it.contentDescription == "Back" }.performClick()
            }
            scenario.awaitText(context.getString(R.string.providers_who))
        }
    } }

    /** The files of the voice on the phone can also be removed while another voice is chosen. */
    @Test fun theVoiceOnThePhoneCanBeRemovedLater() = withSetup(true, true, true) { withoutProviders {
        assumeTrue(PhoneVoice(context).state().first == PhoneVoice.State.MISSING)
        val store = context.getSharedPreferences("phone_voice", Context.MODE_PRIVATE)
        store.edit().putBoolean("failed", true).commit()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                for (name in listOf("Settings", context.getString(R.string.providers))) {
                    scenario.awaitText(name)
                    scenario.onActivity { a ->
                        a.controls().filterIsInstance<TextView>().first { it.text.toString() == name }.let { if (it.hasOnClickListeners()) it else it.parent as View }.performClick()
                    }
                }
                scenario.awaitText(context.getString(R.string.own_voice_title))
                scenario.onActivity { a ->
                    a.controls().filterIsInstance<TextView>().first { it.text.toString() == context.getString(R.string.own_voice_title) }.let { ((it.parent as View).parent as View).performClick() }
                }
                scenario.awaitText(context.getString(R.string.own_voice_failed))
                scenario.onActivity { a ->
                    a.button(context.getString(R.string.own_voice_remove)).performClick()
                    a.controls().single { it.contentDescription == "Back" }.performClick()
                }
                scenario.awaitText(context.getString(R.string.providers_who))
                scenario.onActivity { a -> assertTrue(a.controls().filterIsInstance<TextView>().none { it.text.toString() == context.getString(R.string.own_voice_title) }) }
            }
            assertEquals(PhoneVoice.State.MISSING, PhoneVoice(context).state().first)
        } finally { store.edit().clear().commit() }
    } }

    /** They picked their own server, signed in for the voice and closed Halo before the server was set up. */
    @Test fun aSetupThatWasLeftHalfwayAsksAgain() = withSetup(true, true) { withoutProviders {
        setup.edit().remove("providers").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.providers_first))
            scenario.onActivity { assertTrue(StartWidget.views(it).apply(it, FrameLayout(it)).performClick()) }
            scenario.awaitText(context.getString(R.string.providers_first))
        }
    } }

    /** Going back right after "Sign in" must not open the browser any more, and leaves no error. */
    @Test fun goingBackDropsASignIn() = withSetup(true, false, true) { withoutProviders {
        ServerSettings(context).save("https://example.invalid/v1", "some-model", null)
        setup.edit().putBoolean("providers", true).commit()
        Look(context).run { brain = Provider.SELF; voice = Provider.SELF }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun row(text: String) = scenario.onActivity { a ->
                a.controls().filterIsInstance<TextView>().first { it.text.toString() == text }.let { if (it.hasOnClickListeners()) it else it.parent as View }.performClick()
            }
            scenario.awaitText("Settings")
            row("Settings")
            scenario.awaitText(context.getString(R.string.providers))
            row(context.getString(R.string.providers))
            scenario.awaitText(context.getString(R.string.providers_who))
            scenario.choose(R.string.voice, Provider.CHATGPT)
            scenario.awaitText("Sign in with ChatGPT")
            scenario.onActivity { a ->
                a.button("Sign in with ChatGPT").performClick()
                a.controls().single { it.contentDescription == "Back" }.performClick()
            }
            SystemClock.sleep(3_000)
            assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, scenario.state)
            assertEquals(Provider.SELF, Look(context).voice)
            scenario.choose(R.string.voice, Provider.CHATGPT)
            scenario.awaitText("Sign in with ChatGPT")
            scenario.onActivity { a -> assertTrue(a.controls().filterIsInstance<TextView>().none { "didn" in it.text }) }
        }
    } }

    /** The same during the first setup, when no choice counts yet. */
    @Test fun goingBackDropsASignInDuringTheFirstSetup() = withSetup(true, false) { withoutProviders {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.providers_first))
            scenario.onActivity { it.button(context.getString(R.string.next_step)).performClick() }
            scenario.awaitText("Sign in with ChatGPT")
            scenario.onActivity { a ->
                a.button("Sign in with ChatGPT").performClick()
                a.controls().single { it.contentDescription == "Back" }.performClick()
            }
            SystemClock.sleep(3_000)
            assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, scenario.state)
            scenario.awaitText(context.getString(R.string.providers_first))
        }
    } }

    /** Signing out starts the choice again, so half of a new one never counts. */
    @Test fun signingOutForgetsThatTheChoiceWasMade() = withSetup(true, true, true) { withoutProviders {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun row(text: String) = scenario.onActivity { a ->
                a.controls().filterIsInstance<TextView>().first { it.text.toString() == text }.let { if (it.hasOnClickListeners()) it else it.parent as View }.performClick()
            }
            scenario.awaitText("Settings")
            row("Settings")
            scenario.awaitText("Sign out")
            row("Sign out")
            scenario.awaitText(context.getString(R.string.providers_first))
            assertFalse(setup.getBoolean("providers", false))
        }
    } }

    /** What people chose before there were two settings. */
    @Test fun olderChoicesCarryOver() = withoutProviders {
        val look = context.getSharedPreferences("look", android.content.Context.MODE_PRIVATE)
        val server = ServerSettings(context)
        val before = if (look.contains("live")) look.getBoolean("live", false) else null
        try {
            look.edit().remove("live").commit()
            assertEquals(Provider.CHATGPT to Provider.CHATGPT, Look(context).run { brain to voice })
            // OpenAI voice did everything itself, also with a voice server for the phone's lines.
            val speech = ServerSettings(context, ServerSettings.SPEECH)
            speech.save("https://example.invalid/v1", "some-voice", null)
            speech.enabled = true
            assertEquals(Provider.CHATGPT to Provider.CHATGPT, Look(context).run { brain to voice })
            speech.store.edit().clear().commit()
            server.save("https://example.invalid/v1", "some-model", null)
            server.enabled = true
            assertEquals(Provider.SELF to Provider.SELF, Look(context).run { brain to voice })
            look.edit().putBoolean("live", true).commit()
            assertEquals(Provider.SELF to Provider.CHATGPT, Look(context).run { brain to voice })
        } finally { look.edit().apply { if (before == null) remove("live") else putBoolean("live", before) }.commit() }
    }

    @Test fun welcomeGreetsAndAsksWhoYouAre() = withSetup(false, false) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val name = Memory(context).name
            scenario.awaitText(if (name.isEmpty()) context.getString(R.string.welcome_title_no_name)
                else context.getString(R.string.welcome_title, name))
            scenario.onActivity { it.button("Next").performClick() }
            scenario.awaitText(context.getString(if (HaloUser(context).available) R.string.user_title else R.string.providers_first))
            scenario.onActivity { a ->
                a.controls().single { it.contentDescription == "Back" }.performClick()
                assertTrue(a.button("Next").isShown)
            }
        }
    }

    @Test fun theProvidersAskForTheSignInAndGoBack() = withSetup(true, false) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.providers_first))
            scenario.onActivity { it.button(context.getString(R.string.next_step)).performClick() }
            scenario.awaitText("I'm powered by ChatGPT")
            scenario.awaitText(context.getString(R.string.sharing_notice))
            scenario.onActivity { a ->
                a.controls().single { it.contentDescription == "Back" }.performClick()
                assertTrue(a.button(context.getString(R.string.next_step)).isShown)
                a.controls().single { it.contentDescription == "Back" }.performClick()
                assertTrue(a.button("Next").isShown)
            }
        }
    }

    @Test fun skipPersistsAndStartCanRecoverAccess() = withSetup(true, true) {
        assumeFalse(SkydiveWindows.instance != null)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText("I can use any app you ask me to")
            val detail = context.getString(R.string.enable_controls, context.getString(R.string.controls_name))
            val stock = AccessGuide.current() == AccessGuide.ANDROID
            scenario.awaitText(if (stock) detail + "\n" + context.getString(R.string.access_expected) else detail)
            scenario.onActivity { a ->
                assertTrue(a.controls().none { it is GalaxyGuideView })
                assertTrue(a.button("Enable app access").isEnabled)
                a.button("Skip for now").performClick()
            }
            scenario.awaitText("Start")
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a ->
                assertTrue(setup.getBoolean("finished", false))
                assertEquals(1, a.controls().filterIsInstance<Button>().count())
                assertTrue(a.controls().none { it is EditText })
                val start = a.button("Start")
                assertEquals("Start Halo with voice", start.contentDescription)
                start.performClick()
                assertTrue(a.button("Enable app access").isEnabled)
                a.button("Skip for now").performClick()
                assertTrue(a.button("Start").isEnabled)
            }
        }
    }

    @Test fun finishedSetupOffersTheAssistantStepOnce() = withSetup(true, true, true) {
        val roles = context.getSystemService(android.app.role.RoleManager::class.java)
        assumeFalse(roles.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT))
        setup.edit().remove("asked_assistant").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.awaitText(context.getString(R.string.assistant_title))
            scenario.onActivity { a ->
                assertTrue(a.button(context.getString(R.string.open_assistant_settings)).isEnabled)
                a.button("Skip for now").performClick()
            }
            scenario.awaitText("Start")
        }
        ActivityScenario.launch(MainActivity::class.java).use { it.awaitText("Start") }
    }

    /** Common messengers are on from the start. No browser and no mail app is, and the user's own choice stays. */
    @Test fun theUserChoosesWhereHaloMaySend() = withSetup(true, true, true) {
        val store = context.getSharedPreferences("look", Context.MODE_PRIVATE)
        val before = store.getStringSet("send_apps", null)?.toSet()
        store.edit().remove("send_apps").commit()
        assertTrue(Look(context).sendApps.containsAll(listOf("com.whatsapp", "org.telegram.messenger", "com.openai.chatgpt")))
        for (app in listOf("com.android.chrome", "org.mozilla.firefox", "com.google.android.gm", "com.paypal.android.p2pmobile", context.packageName)) assertFalse(app, app in Look(context).sendApps)
        fun lists() = WindowInspector.getGlobalWindowViews().flatMap { it.descendants() }.filterIsInstance<android.widget.ListView>().filter { it.isShown }
        try {
            Page.open { page ->
                fun press(text: String): Boolean {
                    var found = false
                    page.onActivity { a -> a.controls().filterIsInstance<TextView>().firstOrNull { it.text.toString() == text }?.let {
                        found = true
                        (if (it.hasOnClickListeners()) it else it.parent as View).performClick()
                    } }
                    return found
                }
                fun wait(what: String, ready: () -> Boolean) {
                    val end = SystemClock.uptimeMillis() + 15_000
                    while (!ready()) { assertTrue("Never saw $what", SystemClock.uptimeMillis() < end); SystemClock.sleep(100) }
                }
                wait("Settings") { press(context.getString(R.string.settings)) }
                // A second tap while the names are read must not open a second list.
                wait("the setting") { press(context.getString(R.string.send_apps)) }
                press(context.getString(R.string.send_apps))
                wait("the apps") { var there = false; page.onActivity { there = lists().any { it.count > 0 } }; there }
                SystemClock.sleep(1_500)
                page.onActivity {
                    val list = lists().single()
                    val off = (0 until list.count).first { !list.isItemChecked(it) }
                    list.performItemClick(list.adapter.getView(off, null, list), off, list.adapter.getItemId(off))
                    WindowInspector.getGlobalWindowViews().flatMap { it.descendants() }.filterIsInstance<Button>().single { it.isShown && it.text.toString() == context.getString(android.R.string.ok) }.performClick()
                }
                wait("the choice") { store.contains("send_apps") }
                assertTrue(Look(context).sendApps.contains("com.whatsapp"))
                assertEquals(1, (store.getStringSet("send_apps", null)!! - Look.MESSENGERS).size)
            }
        } finally { store.edit().apply { if (before == null) remove("send_apps") else putStringSet("send_apps", before) }.commit() }
    }

    @Test fun settingsHoldEverythingAndGoBackHome() = withSetup(true, true, true) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            fun MainActivity.row(title: String) = controls().filterIsInstance<TextView>().single { it.text.toString() == title && it.parent is LinearLayout &&
                (it.parent as View).hasOnClickListeners() }.parent as View
            scenario.awaitText("Settings")
            scenario.onActivity { a ->
                a.controls().filterIsInstance<TextView>().single { it.text.toString() == "Settings" }.performClick()
            }
            // The rows have a size only after the next layout.
            var ready = false
            for (i in 0 until 50) {
                scenario.onActivity { a -> ready = a.row("Reset Halo").height > 0 }
                if (ready) break
                android.os.SystemClock.sleep(100)
            }
            scenario.onActivity { a ->
                for (title in (if (Look(context).voice == Provider.SELF) listOf(context.getString(R.string.phone_voice), "Speaking speed") else emptyList()) + listOf("Pointer", "Glow", "Close button", "Providers", "Memory", "Workflows", "Talks", "Calls, texts and calendar",
                    "Default assistant", "Add Widget to Home", "Add to Quick Settings", "Copy last session log", "Switch account or workspace", "Sign out", "Reset Halo"))
                    assertTrue(title, a.row(title).run { isShown && height >= a.dp(56) })
                // Outside a session there is no microphone to mute.
                assertTrue(a.controls().filterIsInstance<TextView>().none { it.text.toString() == "Microphone" })
                a.controls().single { it.contentDescription == "Back" }.performClick()
                assertTrue(a.button("Start").isShown)
                a.controls().filterIsInstance<TextView>().single { it.text.toString() == "Settings" }.performClick()
                a.row("Reset Halo").performClick()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val buttons = WindowInspector.getGlobalWindowViews().asSequence().flatMap { it.descendants() }
                    .filterIsInstance<Button>().filter { it.isShown }.toList()
                assertTrue(buttons.any { it.text.toString() == context.getString(R.string.reset_erase) })
                // Running setup again keeps everything else.
                buttons.single { it.text.toString() == context.getString(R.string.reset_setup) }.performClick()
            }
            scenario.onActivity { a -> assertTrue(a.controls().any { it is WelcomeView }) }
            assertFalse(setup.contains("asked_assistant"))
            // It asks for the login and the providers as the first time, and goes on from there. Someone who had finished setup can still say no.
            scenario.onActivity { it.button("Next").performClick() }
            if (HaloUser(context).available) {
                scenario.awaitText(context.getString(R.string.user_title))
                scenario.onActivity { it.button(context.getString(R.string.user_later)).performClick() }
            }
            scenario.awaitText(context.getString(R.string.providers_first))
            scenario.onActivity { it.button(context.getString(R.string.next_step)).performClick() }
            scenario.awaitText("I can use any app you ask me to")
            assertTrue(setup.getBoolean("finished", false))
            assertEquals("test-only", account.getString("session", null))
            setup.edit().putBoolean("asked_assistant", true).putBoolean("asked_user", true).commit()
        }
    }

    @Test fun aShortcutStillStartsWhileSetupIsReplayed() = aShortcutStartsFromSetup(finished = true)
    @Test fun aShortcutStillStartsBeforeSetupIsFinished() = aShortcutStartsFromSetup(finished = false)

    private fun aShortcutStartsFromSetup(finished: Boolean) = withSetup(false, true, finished) {
        assumeFalse(SkydiveWindows.instance != null)
        setup.edit().remove("asked_assistant").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a ->
                assertTrue(a.controls().any { it is WelcomeView })
                assertTrue(StartWidget.views(a).apply(a, FrameLayout(a)).performClick())
            }
            // Start reached the same access gate as on Home.
            scenario.awaitText("Enable app access")
            // Skipping access goes back to Home, not to the assistant step, because a start was waiting.
            scenario.onActivity { it.button("Skip for now").performClick() }
            scenario.onActivity { assertTrue(it.button("Start").isEnabled) }
        }
    }

    @Test fun widgetOfferAppearsAtMostOnceAndSkipsExistingWidgets() = withSetup(true, true, true) {
        setup.edit().remove("widget_offer").commit()
        val manager = AppWidgetManager.getInstance(context)
        val provider = android.content.ComponentName(context, StartWidget::class.java)
        assertFalse(StartWidget.takeOffer(context, setup))
        StartWidget.sessionCompleted(context)
        assertEquals(manager.isRequestPinAppWidgetSupported && manager.getAppWidgetIds(provider).isEmpty(),
            StartWidget.takeOffer(context, setup))
        StartWidget.sessionCompleted(context)
        assertFalse(StartWidget.takeOffer(context, setup))
    }

    @Test fun quickSettingsTileIsDiscoverableAndSystemProtected() {
        val query = Intent(TileService.ACTION_QS_TILE).setPackage(context.packageName)
        val service = context.packageManager.queryIntentServices(query, PackageManager.GET_META_DATA).single().serviceInfo
        assertTrue(service.metaData.getBoolean(TileService.META_DATA_TOGGLEABLE_TILE))
        assertEquals(StartTile::class.java.name, service.name)
        assertTrue(service.exported)
        assertEquals(android.Manifest.permission.BIND_QUICK_SETTINGS_TILE, service.permission)
        val start = StartWidget.startIntent(context)
        assertTrue(start.isActivity)
        assertTrue(start.isImmutable)
    }

    @Test fun liveWidgetIsInvisibleAndInertUntilTheSessionEnds() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val idle = StartWidget.views(context, live = false)
            val live = StartWidget.views(context, live = true)
            val widget = idle.apply(context, FrameLayout(context))
            fun checkIdle() {
                assertEquals(View.VISIBLE, widget.visibility)
                assertEquals("Start Halo", widget.contentDescription)
                assertTrue(widget.hasOnClickListeners())
            }
            checkIdle()
            live.reapply(context, widget)
            assertEquals(View.INVISIBLE, widget.visibility)
            assertNull(widget.contentDescription)
            assertFalse(widget.hasOnClickListeners())
            assertFalse(widget.performClick())
            idle.reapply(context, widget)
            checkIdle()
        }
    }

    @Test fun widgetRequestsOneCellAndUsesTheSameAccessGate() = withSetup(true, true, true) {
        assumeFalse(SkydiveWindows.instance != null)
        val provider = AppWidgetManager.getInstance(context).installedProviders
            .single { it.provider.packageName == context.packageName }
        assertEquals(context.getString(R.string.app_name), context.applicationInfo.loadLabel(context.packageManager).toString())
        assertEquals("Start Halo", provider.loadLabel(context.packageManager))
        assertEquals("Start a voice session with Halo.", provider.loadDescription(context).toString())
        assertEquals(1, provider.targetCellWidth)
        assertEquals(1, provider.targetCellHeight)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { a ->
                val widget = StartWidget.views(a, live = true).apply(a, FrameLayout(a))
                assertFalse(widget.performClick())
                StartWidget.views(a).reapply(a, widget)
                assertTrue(widget.performClick())
            }
            scenario.awaitText("Enable app access")
            scenario.onActivity { it.button("Skip for now").performClick() }
            scenario.recreate()
            scenario.onActivity { assertTrue(it.button("Start").isEnabled) }
        }
    }

    // The Talks page.

    private val talksFolder get() = java.io.File(context.noBackupFilesDir, "talks")
    private val hour = 3_600_000L
    private val may = java.time.LocalDate.of(2026, 5, 1).atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    /** Keeps one talk as a session does. The user begins, and then it goes back and forth. */
    private fun keep(at: Long, lines: List<String>, sources: List<Said.Source> = emptyList()): Long {
        val said = Said({ at })
        val keeping = Talks.of(context).keep(said) { true }
        said.cite(lines, sources)
        for ((i, line) in lines.withIndex()) said.add(if (i % 2 == 0) Said.Who.YOU else Said.Who.HALO, line)
        keeping.end()
        return at
    }
    /** Without talks before and after it. Someone's own talks are never touched. */
    private fun withTalks(body: () -> Unit) = withSetup(true, true, true) {
        assumeTrue(Talks.of(context).list().get().isEmpty())
        val before = choices.all["keep_talks"] as? Boolean
        choices.edit().remove("keep_talks").commit()
        try { body() } finally {
            Talks.of(context).deleteAll().get()
            choices.edit().remove("keep_talks").apply { before?.let { putBoolean("keep_talks", it) } }.commit()
        }
    }
    private fun ActivityScenario<MainActivity>.openTalks() {
        awaitText("Settings")
        press("Settings")
        awaitText(context.getString(R.string.talks))
        press(context.getString(R.string.talks))
        awaitText(context.getString(R.string.keep_talks))
    }
    /** Presses the last button with this name, also one of a dialog. */
    private fun confirm(name: Int) {
        val end = SystemClock.uptimeMillis() + 4_000
        var done = false
        while (!done) {
            assertTrue("No button ${context.getString(name)}", SystemClock.uptimeMillis() < end)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                WindowInspector.getGlobalWindowViews().drop(1).flatMap { it.descendants() }.filterIsInstance<Button>().firstOrNull { it.isShown && it.text.toString() == context.getString(name) }?.let { it.performClick(); done = true }
            }
            SystemClock.sleep(50)
        }
    }
    private fun kept() = Talks.of(context).list().get().map { it.id }

    /** Each delete asks first, and the list is right after it, also after the page was built again. */
    @Test fun theTalksPageListsAndDeletes() = withTalks {
        val rome = keep(may, listOf("What should we do in Rome?", "Start in Trastevere."))
        val oslo = keep(may + hour, listOf("מה עם אוסלו in winter?", "קר שם, but it is worth it."))
        val broken = may + 2 * hour
        java.io.File(talksFolder, "$broken.jsonl").writeText("not json")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.openTalks()
            val words = listOf(context.getString(R.string.talk_unreadable), "מה עם אוסלו in winter?", "What should we do in Rome?")
            scenario.awaitText(words[2])
            picture("talks-list")
            scenario.onActivity { a -> assertEquals(words, a.controls().filterIsInstance<TextView>().map { it.text.toString() }.filter { it in words }.toList()) }
            scenario.press("What should we do in Rome?")
            scenario.awaitText("Start in Trastevere.")
            picture("talks-one")
            // The one that is open stays open.
            scenario.recreate()
            scenario.awaitText("Start in Trastevere.")
            scenario.press(context.getString(R.string.delete_this_talk))
            confirm(android.R.string.cancel)
            assertEquals(listOf(broken, oslo, rome), kept())
            scenario.press(context.getString(R.string.delete_this_talk))
            confirm(R.string.delete)
            scenario.awaitText(context.getString(R.string.keep_talks))
            scenario.awaitText(words[1])
            assertEquals(listOf(broken, oslo), kept())
            assertFalse(scenario.sees("Rome"))
            scenario.recreate()
            scenario.awaitText(words[1])
            assertFalse(scenario.sees("Rome"))
            // Also one that can't be read.
            scenario.press(words[0])
            scenario.awaitText(context.getString(R.string.delete_this_talk))
            scenario.press(context.getString(R.string.delete_this_talk))
            confirm(R.string.delete)
            scenario.awaitText(words[1])
            assertEquals(listOf(oslo), kept())
            scenario.press(context.getString(R.string.delete_talks))
            confirm(android.R.string.cancel)
            assertEquals(listOf(oslo), kept())
            scenario.press(context.getString(R.string.delete_talks))
            confirm(R.string.delete_all)
            scenario.awaitText(context.getString(R.string.no_talks))
            assertTrue(kept().isEmpty())
            scenario.onActivity { a -> assertTrue(a.controls().filterIsInstance<Button>().none { it.text.toString() == context.getString(R.string.delete_talks) }) }
            scenario.back()
            scenario.awaitText(context.getString(R.string.workflows))
        }
    }

    /** A folder with something in it can't be deleted like a file. */
    /** Typed and spoken words share a talk, and typing needs no session. */
    @Test fun aTalkCanBeTyped() = withTalks {
        val before = Outside.now
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val chat = { address: String, key: String, model: String, briefing: String, role: Role -> object : ServerChat(address, key, model, briefing, role) {
            override fun send(body: org.json.JSONObject, wanted: Call): org.json.JSONObject {
                asked.add(body.toString())
                return org.json.JSONObject().put("choices", org.json.JSONArray().put(org.json.JSONObject().put("message", org.json.JSONObject().put("content", "Answer ${asked.size}."))))
            }
        } }
        Outside.now = Outside(chat = chat, plan = { _, briefing, role -> chat("", "", role.model, briefing, role) })
        try {
            keep(may, listOf("What should we do in Rome?", "Start in Trastevere."))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.openTalks()
                scenario.press("What should we do in Rome?")
                scenario.awaitText("Start in Trastevere.")
                fun type(text: String) {
                    scenario.onActivity { a -> a.controls().filterIsInstance<android.widget.EditText>().single { it.hint == context.getString(R.string.write_to_halo) }.setText(text) }
                    scenario.press(context.getString(R.string.send))
                }
                type("And for dinner?")
                scenario.awaitText("Answer 1.")
                assertTrue(asked.single(), "Start in Trastevere." in asked.single() && "And for dinner?" in asked.single())
                scenario.back()
                scenario.awaitText(context.getString(R.string.new_talk))
                type("What about Oslo?")
                scenario.awaitText("Answer 2.")
                assertFalse(asked.last(), "Trastevere" in asked.last())
                picture("talks-typed")
            }
            assertEquals(2, kept().size)
        } finally {
            Outside.now = before
            TaskRun.tasks(context).delete(null)
        }
    }

    @Test fun sharingNeedsAQuestionAndOneTapAndUsesOnlyConversation() = withTalks {
        val original = Outside.now
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val role = context.getSystemService(android.app.role.RoleManager::class.java)!!
        val held = role.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)
        val request = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(context.packageName)
            .putExtra(Intent.EXTRA_TEXT, "Call Dana").putExtra(inc.`fun`.joyride.skydive.SkydiveForeground.TALK, may)
        request.clipData = android.content.ClipData.newRawUri("preview", android.net.Uri.parse("content://example.invalid/thumbnail"))
        val provider = Look(context).talk
        try {
            Look(context).talk = Provider.CHATGPT
            Outside.now = Outside(plan = { _, briefing, side ->
                check(side === Role.SHARED && briefing.isEmpty() && !side.search)
                object : ServerChat("", "", side.model, briefing, side) {
                    override fun send(body: org.json.JSONObject, wanted: Call): org.json.JSONObject {
                        asked.add(body.toString())
                        return org.json.JSONObject("""{"choices":[{"message":{"content":"A translation."}}]}""")
                    }
                }
            })
            keep(may, listOf("Earlier talk", "Unrelated answer"))
            val start = SystemClock.elapsedRealtime()
            ActivityScenario.launch<ShareText>(request).use { scenario ->
                scenario.onActivity { a ->
                    val views = a.window.decorView.descendants()
                    assertTrue(views.filterIsInstance<TextView>().any { it.text.toString() == "Call Dana" })
                    views.filterIsInstance<Button>().single { it.text == context.getString(R.string.send) }.performClick()
                    views.filterIsInstance<EditText>().single().setText("Translate")
                }
                scenario.recreate()
                assertEquals(listOf(may), kept())
                assertTrue(asked.isEmpty())
                scenario.onActivity { a ->
                    val views = a.window.decorView.descendants()
                    assertEquals("Translate", views.filterIsInstance<EditText>().single().text.toString())
                    val button = views.filterIsInstance<Button>().single { it.text == context.getString(R.string.send) }
                    button.performClick()
                    button.performClick()
                }
                val end = SystemClock.elapsedRealtime() + 10_000
                while (Talks.of(context).last().get()?.lines?.lastOrNull()?.text != "A translation.") {
                    assertTrue("No shared answer", SystemClock.elapsedRealtime() < end)
                    SystemClock.sleep(50)
                }
                android.util.Log.i("ShareTextTest", "Launch through mock answer including recreation: ${SystemClock.elapsedRealtime() - start} ms")
            }
            assertEquals(2, kept().size)
            val body = asked.single()
            assertTrue("Call Dana" in body && "Translate" in body && "Unrelated answer" !in body && !org.json.JSONObject(body).has("tools"))
            assertEquals(listOf("Translate", "A translation."), Talks.of(context).last().get()!!.lines.map { it.text })
            assertTrue(Talks.of(context).last().get()!!.outside)
            assertEquals(held, role.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT))
        } finally {
            Look(context).talk = provider
            Outside.now = original
            TaskRun.tasks(context).delete(null)
        }
    }

    @Test fun aShareRetriesADroppedConnectionButNeverAToolCall() = withTalks {
        val queue = TaskRun.tasks(context)
        assumeTrue(queue.all().isEmpty())
        val original = Outside.now
        var attempts = 0
        Outside.now = Outside(plan = { _, briefing, side ->
            object : ServerChat("", "", side.model, briefing, side) {
                override fun send(body: org.json.JSONObject, wanted: Call): org.json.JSONObject {
                    return when (++attempts) {
                        1 -> throw java.net.ProtocolException("unexpected end of stream")
                        2 -> org.json.JSONObject("""{"choices":[{"message":{"content":"Tuesday."}}]}""")
                        else -> org.json.JSONObject("""{"choices":[{"message":{"tool_calls":[{"function":{"name":"use_phone"}}]}}]}""")
                    }
                }
            }
        })
        fun share(): Tasks.Task {
            val talk = Talks.of(context).begin("Which day?", outside = true).get()!!
            return queue.add(talk, "Which day?", true, "Meet on Tuesday", ChatLogin(context).destination)
        }
        fun runQueue() = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5000) { TaskRun.start(context) {}.join() } }
        try {
            Look(context).talk = Provider.CHATGPT
            val first = share()
            runQueue()
            assertEquals(Tasks.State.QUEUED, queue.one(first.id)!!.state)
            assertEquals(first.shared, queue.one(first.id)!!.shared)
            runQueue()
            assertEquals(Tasks.State.COMPLETED, queue.one(first.id)!!.state)
            assertEquals(listOf("Which day?", "Tuesday."), Talks.of(context).one(first.talk).get()!!.lines.map { it.text })
            val second = share()
            runQueue()
            assertEquals(Tasks.State.FAILED, queue.one(second.id)!!.state)
            assertEquals(context.getString(R.string.share_reply_failed), queue.one(second.id)!!.result)
            assertEquals(3, attempts)
        } finally {
            Outside.now = original
            queue.delete(null)
        }
    }

    @Test fun aQueuedShareCannotFollowAnAccountSwitch() = withTalks {
        val old = account.getString("generation", null)
        val original = Outside.now
        val queue = TaskRun.tasks(context)
        assumeTrue(queue.all().isEmpty())
        val reached = java.util.concurrent.atomic.AtomicBoolean()
        Outside.now = Outside(plan = { _, _, _ -> reached.set(true); error("Must not send") },
            chat = { _, _, _, _, _ -> reached.set(true); error("Must not send") })
        fun checkSwitch(destination: String, switch: () -> Unit) {
            val talk = Talks.of(context).begin("Translate", outside = true).get()!!
            val task = queue.add(talk, "Translate", true, "hello", destination)
            switch()
            kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5000) { TaskRun.start(context) {}.join() } }
            assertFalse(reached.get())
            assertEquals(Tasks.State.FAILED, queue.one(task.id)!!.state)
            assertEquals("", queue.one(task.id)!!.shared)
        }
        try {
            Look(context).talk = Provider.CHATGPT
            checkSwitch(ChatLogin(context).destination) { account.edit().putString("generation", "another").commit() }
            withoutProviders {
                val server = ServerSettings(context)
                server.save("https://first.invalid/v1", "model", null)
                Look(context).talk = Provider.SELF
                checkSwitch(server.destination) { server.save("https://second.invalid/v1", "model", null) }
                checkSwitch(server.destination) { Look(context).keepTalks = false }
            }
        } finally {
            account.edit().putString("generation", old).commit()
            Outside.now = original
            queue.delete(null)
        }
    }

    @Test fun aTalkThatCannotBeDeletedStays() = withTalks {
        java.io.File(talksFolder, "$may.jsonl/inside").mkdirs()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.openTalks()
            scenario.awaitText(context.getString(R.string.talk_unreadable))
            scenario.press(context.getString(R.string.talk_unreadable))
            scenario.awaitText(context.getString(R.string.delete_this_talk))
            scenario.press(context.getString(R.string.delete_this_talk))
            confirm(R.string.delete)
            scenario.awaitText(context.getString(R.string.talk_not_deleted))
            scenario.awaitText(context.getString(R.string.delete_this_talk))
            assertEquals(listOf(may), kept())
        }
    }

    @Test fun turningTalksOffKeepsTheOldOnes() = withTalks {
        keep(may, listOf("What should we do in Rome?", "Start in Trastevere."))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.openTalks()
            scenario.awaitText(context.getString(R.string.talks_on))
            scenario.press(context.getString(R.string.keep_talks))
            scenario.awaitText(context.getString(R.string.talks_off))
            assertFalse(Look(context).keepTalks)
            assertEquals(listOf(may), kept())
            scenario.awaitText("What should we do in Rome?")
            scenario.recreate()
            scenario.awaitText(context.getString(R.string.talks_off))
            scenario.press(context.getString(R.string.keep_talks))
            scenario.awaitText(context.getString(R.string.talks_on))
            assertTrue(Look(context).keepTalks)
        }
    }

    /** Nothing opens by itself, and what is no web page can't be opened. */
    @Test fun onlyATapOpensASource() = InstrumentationRegistry.getInstrumentation().runOnMainSync {
        val visits = mutableListOf<String>()
        val sources = listOf(Said.Source("A guide", "https://example.com/rome"), Said.Source("", "https://example.org/a"), Said.Source("A trick", "intent://example.com#Intent;end"))
        val view = TalksView(context, may, Look(context), "ChatGPT", {}, { _, _ -> }, visits::add) {}
        view.talk(Talks.Kept(may, listOf(Talks.Line(may, true, "What about Rome?"), Talks.Line(may, false, "Go there.", sources))))
        assertTrue(visits.isEmpty())
        val links = view.descendants().filter { it.contentDescription?.startsWith("Open ") == true }.toList()
        assertEquals(listOf("Open A guide on example.com", "Open example.org on example.org"), links.map { it.contentDescription.toString() })
        links.forEach { it.performClick() }
        assertEquals(sources.take(2).map { it.url }, visits)
        val trick = view.descendants().filterIsInstance<TextView>().single { it.text.toString() == "A trick" }
        assertFalse(trick.isClickable || (trick.parent as View).isClickable)
    }

    /** A long talk comes in parts. With the largest text on a small phone, nothing is cut off, and each button says which talk it is about. */
    @Test fun aLongTalkFitsWithLargeText() = InstrumentationRegistry.getInstrumentation().runOnMainSync {
        val large = context.createConfigurationContext(Configuration(context.resources.configuration).apply { fontScale = 2f })
        fun View.lay() {
            measure(View.MeasureSpec.makeMeasureSpec(context.dp(320), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            layout(0, 0, measuredWidth, measuredHeight)
            for (text in descendants().filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE && it.text.isNotEmpty() }) {
                assertTrue("${text.text}", text.width > 0 && text.layout.height <= text.height - text.paddingTop - text.paddingBottom)
                assertTrue("${text.text}", (0 until text.lineCount).none { text.layout.getLineMax(it) > text.width + 1 })
            }
            for (button in descendants().filter { it.hasOnClickListeners() }) assertTrue(button.height >= context.dp(48))
        }
        val lines = (1..120).map { Talks.Line(may, it % 2 == 1, if (it % 3 == 0) "שורה מספר $it with some English in it" else "Line number $it " + "and more ".repeat(20)) }
        val asked = mutableListOf<Pair<Long?, String>>()
        val one = TalksView(large, may, Look(context), "ChatGPT", {}, { id, question -> asked.add(id to question) }, {}) {}
        one.talk(Talks.Kept(may, lines))
        fun shown() = one.descendants().filterIsInstance<TextView>().count { text -> lines.any { it.text == text.text.toString() } }
        for (count in listOf(50, 100, 120)) {
            one.lay()
            assertEquals(count, shown())
            one.descendants().filterIsInstance<TextView>().singleOrNull { it.text.toString() == context.getString(R.string.more_of_talk) }?.let { (it.parent as View).performClick() }
        }
        val delete = one.descendants().filterIsInstance<Button>().single { it.contentDescription != null }
        assertTrue("${delete.contentDescription}", "2026" in delete.contentDescription && "Line number 1 " in delete.contentDescription)
        delete.performClick()
        assertEquals(may, asked.single().first)
        assertTrue(asked.single().second, "2026" in asked.single().second && "Line number 1 " in asked.single().second)
        val opened = mutableListOf<Long>()
        val all = TalksView(large, null, Look(context), "ChatGPT", opened::add, { _, _ -> }, {}) {}
        all.lay()
        all.list(List(120) { Talks.Head(may - it * hour, "Talk number $it, מה שלומך") })
        all.lay()
        fun rows() = all.descendants().filterIsInstance<TextView>().filter { it.text.startsWith("Talk number") }.toList()
        assertEquals(50, rows().size)
        (all.descendants().filterIsInstance<TextView>().single { it.text.toString() == context.getString(R.string.older_talks) }.parent as View).performClick()
        assertEquals(100, rows().size)
        (rows()[60].parent.parent as View).performClick()
        assertEquals(listOf(may - 60 * hour), opened)
    }
}
