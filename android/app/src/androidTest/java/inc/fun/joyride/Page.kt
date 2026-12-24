package inc.`fun`.joyride

import android.content.Intent
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage

/** Halo's own page in a test. ActivityScenario waits for a quiet screen, and Halo's dots never stop, so on a slow emulator it can wait forever. */
internal class Page private constructor(private val activity: MainActivity) {
    fun onActivity(run: (MainActivity) -> Unit) = driver.runOnMainSync { run(activity) }

    companion object {
        private val driver get() = InstrumentationRegistry.getInstrumentation()
        private fun resumed(): List<MainActivity> {
            var found = emptyList<MainActivity>()
            driver.runOnMainSync { found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>() }
            return found
        }

        /** Opens a new page, runs [test] on the test's own thread and closes the page. */
        fun open(test: (Page) -> Unit) {
            val before = resumed()
            val context = driver.targetContext
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            val end = SystemClock.uptimeMillis() + 60_000
            var now: MainActivity? = null
            while (now == null) {
                check(SystemClock.uptimeMillis() < end) { "Halo's page did not open" }
                now = resumed().firstOrNull { it !in before }
                if (now == null) SystemClock.sleep(50)
            }
            val page = Page(now)
            try { test(page) } finally { page.onActivity { it.finishAndRemoveTask() } }
        }
    }
}
