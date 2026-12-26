package inc.`fun`.joyride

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
import inc.`fun`.joyride.art.HomeView
import inc.`fun`.joyride.art.Setting
import inc.`fun`.joyride.art.SettingsPage
import inc.`fun`.joyride.art.GalaxyGuideView
import inc.`fun`.joyride.art.SetupView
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

    // Simulate only the presence of an account. No browser, network, access grant or projection.
    private fun withSetup(welcomed: Boolean, signedIn: Boolean, finished: Boolean = false, body: () -> Unit) {
        assumeFalse(account.contains("session"))
        val saved = setup.all
        try {
            setup.edit().putBoolean("welcomed", welcomed).putBoolean("finished", finished).putBoolean("providers", signedIn)
                .putBoolean("asked_assistant", true).putBoolean("asked_user", true).commit()
            if (signedIn) account.edit().putString("session", "test-only").commit()
            body()
        } finally {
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
    private fun ActivityScenario<MainActivity>.awaitDialog(find: () -> View?) {
        val deadline = SystemClock.uptimeMillis() + 6000
        var found = false
        while (!found && SystemClock.uptimeMillis() < deadline) { onActivity { found = find() != null }; SystemClock.sleep(40) }
        assertTrue("No question", found)
        SystemClock.sleep(500)
    }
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
                assertEquals(setOf(R.string.halo_user, R.string.providers, R.string.memory, R.string.workflows, R.string.phone_access, R.string.send_apps, R.string.default_assistant, R.string.watch,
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
            // Android doesn't delete what is in a folder that nobody may change, so clearing can't be finished yet.
            val stuck = java.io.File(context.noBackupFilesDir, "skills/stuck").apply { mkdirs(); java.io.File(this, "SKILL.md").writeText("x"); setWritable(false) }
            fun dialog(name: Int) = android.view.inspector.WindowInspector.getGlobalWindowViews().flatMap { it.descendants() }.filterIsInstance<TextView>().lastOrNull { it.isShown && it.text.toString() == context.getString(name) }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                try {
                    // Nobody can set up anything that would be cleared later, with or without a login in this build.
                    repeat(2) {
                        scenario.awaitDialog { dialog(R.string.user_clearing) }
                        assertTrue(PhoneCopy(context).leaving)
                        scenario.onActivity { a -> assertFalse("Only the question can be used", a.hasWindowFocus()) }
                        // Android refuses to erase, or agrees and doesn't close Halo yet.
                        val real = MainActivity.erase
                        var asked = 0
                        try {
                            for (agrees in listOf(false, true)) {
                                MainActivity.erase = { asked++; agrees }
                                scenario.onActivity { dialog(R.string.reset_erase)!!.performClick() }
                                SystemClock.sleep(500)
                                scenario.onActivity { MainActivity.update() }
                                scenario.onActivity { assertNotNull("The question is gone after $agrees", dialog(R.string.user_clearing)) }
                            }
                        } finally { MainActivity.erase = real }
                        assertEquals(2, asked)
                        assertTrue(PhoneCopy(context).leaving)
                        if (it == 0) scenario.onActivity { dialog(R.string.user_clear_again)!!.performClick() }
                        SystemClock.sleep(1_000)
                    }
                } finally { stuck.setWritable(true) }
                scenario.onActivity { dialog(R.string.user_clear_again)!!.performClick() }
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

    /** The login ended while a deletion had only begun. A build without Firebase never has a login, and an update to one must not clear the phone either. */
    @Test fun aStartKeepsThePhoneWhenADeletionOnlyBegan() = withSetup(true, true, true) {
        assumeTrue(PhoneCopy(context).run { owner == null && !deleting && !leaving } && Memory(context).run { name.isEmpty() && notes.isEmpty() })
        val phone = PhoneCopy(context)
        try {
            Memory(context).run { name = "Dana"; notes = listOf("likes tea") }
            phone.take("first")
            phone.startDeleting()
            repeat(2) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.awaitText(context.getString(R.string.settings))
                    scenario.onActivity { a -> assertEquals(HaloUser(context).available, a.controls().filterIsInstance<TextView>().any { it.text.toString() == context.getString(R.string.user_unsure_help) }) }
                }
                assertEquals("Dana" to listOf("likes tea"), Memory(context).run { name to notes })
            }
            // Someone who had to log in from the start gets the login first, and not Home.
            if (HaloUser(context).available) {
                setup.edit().remove("asked_user").putBoolean("needs_user", true).commit()
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.awaitText(context.getString(R.string.user_title))
                    scenario.onActivity { a -> assertTrue("There is no way around it", a.controls().filterIsInstance<Button>().none { it.text == context.getString(R.string.user_later) })
                        assertTrue(a.controls().filterIsInstance<TextView>().any { it.text.startsWith(context.getString(R.string.user_unsure_help)) })
                        a.button(context.getString(R.string.reset)).performClick() }
                    scenario.awaitDialog { android.view.inspector.WindowInspector.getGlobalWindowViews().flatMap { it.descendants() }.filterIsInstance<Button>().lastOrNull { it.isShown && it.text.toString() == context.getString(R.string.reset_erase) } }
                }
            }
        } finally {
            context.getSharedPreferences("halo_user", Context.MODE_PRIVATE).edit().clear().commit()
            Memory(context).run { name = ""; notes = emptyList() }
        }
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
        look.edit().remove("voice").commit()
        try { body() } finally {
            look.edit().apply { if (voice == null) remove("voice") else putString("voice", voice) }.commit()
            for (name in listOf(ServerSettings.ANSWERS, ServerSettings.SPEECH)) ServerSettings(context, name).store.edit().clear().commit()
        }
    }
    private fun picture(name: String) {
        SystemClock.sleep(700)
        java.io.File(context.getExternalFilesDir("pictures"), "$name.png").outputStream().use {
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
            scenario.awaitText(context.getString(R.string.sharing_brain_only) + "\n\n" + context.getString(R.string.own_voice_note))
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
                for (title in (if (Look(context).voice == Provider.SELF) listOf(context.getString(R.string.phone_voice), "Speaking speed") else emptyList()) + listOf("Pointer", "Glow", "Close button", "Providers", "Memory", "Workflows", "Calls, texts and calendar",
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
}
