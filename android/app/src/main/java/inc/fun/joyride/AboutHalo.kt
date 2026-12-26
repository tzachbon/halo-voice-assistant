package inc.`fun`.joyride

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import inc.`fun`.joyride.skydive.Diary
import inc.`fun`.joyride.skydive.Look
import inc.`fun`.joyride.skydive.Provider
import inc.`fun`.joyride.skydive.label

/** What Halo knows about itself, for a question such as "what can you do" or "why did you stop". Not for the main thread. */
internal object AboutHalo {
    fun read(context: Context) = guide(context.assets.open("skills/about-halo/SKILL.md").bufferedReader().use { it.readText() }) +
        "\n\n# Halo right now\n" + state(context).joinToString("\n") { "- $it" } +
        "\n\n# The log, without anything that was said or seen\n" + Diary.recent().joinToString("\n").ifEmpty { "Empty." }

    fun guide(file: String) = checkNotNull(Skill.parse(file)).steps

    /** Never an address, a key, a name or a note. */
    private fun state(context: Context): List<String> {
        val look = Look(context)
        val user = HaloUser(context)
        fun allowed(permission: String) = if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) "allowed" else "not allowed"
        return listOf(
            "Version ${context.packageManager.getPackageInfo(context.packageName, 0).versionName} on Android ${Build.VERSION.RELEASE}",
            "Vision and intelligence: ${look.brain.label}. Voice: ${look.voice.label}. Conversation: ${look.talk.label}",
            "Signed in to ChatGPT: ${if (ChatLogin(context).signedIn) "yes" else "no"}",
            // Only the state, never who it is.
            "Halo user: " + when {
                !user.available -> "not part of this copy of Halo"
                !user.loggedIn -> "not logged in"
                user.deleting -> "deletion isn't finished"
                user.foreign -> "logged in, but what is on the phone came from another user, so nothing is synced"
                !user.confirmed -> "email not confirmed, so nothing is synced"
                HaloUser.outcome == CloudCopy.Outcome.TOO_LONG -> "logged in, but the memory is too long to sync"
                HaloUser.outcome == CloudCopy.Outcome.DONE -> "logged in and synced"
                else -> "logged in, not synced right now"
            },
            "Voice server: ${if (look.voice == Provider.SELF && ServerSettings(context, ServerSettings.SPEECH).enabled) "on" else "not used"}",
            "Contacts ${allowed(Manifest.permission.READ_CONTACTS)}, calls ${allowed(Manifest.permission.CALL_PHONE)}, texts ${allowed(Manifest.permission.SEND_SMS)}, " +
                "calendar ${allowed(Manifest.permission.READ_CALENDAR)}",
            "Default assistant: ${if (context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true) "yes" else "no"}",
            "Apps where Halo may press Send after a yes: ${look.sendApps.count(look::sends)}",
            "Keeps talks on the phone: ${if (look.keepTalks) "yes" else "no, the user turned that off, so newer ones can't be found"}",
            "Halo on the watch: ${if (WristService.on(context)) "on" else "off"}",
            "Pointer ${look.pointer.label}, glow ${look.glow.label}, speaking speed ${look.speed.label}, close button ${look.closeButton.label}")
    }
}
