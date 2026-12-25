package inc.`fun`.joyride

/** Whether the user wants Halo to go on without them. Only these wordings count, because Halo closes after it. */
internal object Handoff {
    private val ways = listOf(
        "(?:continue|go on|keep going|keep working|work|do (?:it|this|that)|finish(?: it| this| that)?)(?: on (?:it|this|that))? in the background",
        "(?:continue|go on|keep going) (?:by yourself|on your own|without me)",
        "(?:let me know|tell me|notify me|update me|ping me)(?: about it)? (?:when|once|as soon as) (?:youre|you are|its|it is|thats) (?:done|finished|ready)",
        "ill (?:come|be) back(?: to (?:this|it|that))? later",
        "(?:תמשיך|תמשיכי|להמשיך|תעבוד|תעבדי)(?: עם זה| על זה)? (?:לבד|ברקע|בלעדיי|בלעדי)",
        "(?:תעדכן|תעדכני|תודיע|תודיעי|תגיד|תגידי)(?: אותי| לי) (?:כשסיימת|כשתסיים|כשתסיימי|כשזה מוכן|כשיהיה מוכן|כשזה יהיה מוכן)",
        "(?:אני )?(?:אחזור|חוזר|חוזרת)(?: אליך| אלייך)?(?: לזה)? (?:אחר כך|יותר מאוחר|מאוחר יותר)").joinToString("|")
    private val end = Regex("(?:^| )(?:(?:ok|okay|and|please|then|אוקיי|בבקשה|ו) ?)*(?:$ways)(?:(?: and| then|,)? ו?(?:$ways))*(?: (?:please|thanks|thank you|בבקשה|תודה))*$")

    private val joined = Regex("^ (?:and|then|ו)")

    /** What Halo should do without the user, empty when that is what it does already, or null when they didn't ask for this. */
    fun read(speech: String): String? {
        val words = Names.words(speech)
        val said = words.joinToString(" ")
        val from = end.find(said)?.range?.first ?: return null
        if (from == 0) return ""
        val match = end.find(said)!!.value
        // The user's own spelling. The words come apart at the same places in both.
        val left = said.take(from).split(' ').size
        val spots = Regex("\\S+").findAll(speech).toList()
        val task = if (spots.size == words.size) speech.substring(0, spots[left - 1].range.last + 1) else said.take(from)
        // "Tell Dana to let me know when you're done" is a message. So it has to be a part of its own.
        return task.trimEnd(',', '.', ';', '!', '?', ' ').takeIf { joined.containsMatchIn(match) || it.length < task.trimEnd().length }
    }
}
