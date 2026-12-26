package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Names

/**
 * A question about how far Halo is. It only looks: it answers no card, takes nothing back and changes no task. So it has to be known
 * before a sentence can count as an answer, and no model decides about it.
 */
internal object Status {
    private const val BEFORE = "(?:(?:hey|hi|halo|ok|okay|so|and|well|um+|uh+|tell me|היי|הלו|היילו|אוקיי|אוקי|אז|נו|תגיד לי|תגידי לי) )*"
    private const val AFTER = "(?: (?:now|right now|עד עכשיו|at the moment|so far|yet|already|please|halo|with (?:it|that|this)|on (?:it|that|this)|עכשיו|כרגע|כבר|בבקשה|עם זה|על זה))*"
    // ponytail: only a whole sentence of these. Any other wording goes to the sorter. Not "how is it going" and "מה המצב", which are greetings.
    private val questions = Regex(BEFORE + "(?:" + listOf(
        "how far(?: along)? (?:are you|is it|is that|did you get|have you (?:got|gotten|come))",
        "what are you (?:doing|working on)", "what is halo doing",
        "(?:whats|what is) (?:the|your) (?:status|progress)", "status", "status update", "progress update",
        "are you (?:still working|still at it|(?:almost |nearly )?(?:done|finished)|there yet)",
        "is (?:it|that|this) (?:done|finished)", "(?:did you|have you) finish(?:ed)?(?: it| that)?",
        "(?:whats|what is) (?:still )?left(?: to do)?", "how much is (?:still )?left", "how much longer(?: will (?:it|this|that) take)?", "how long will (?:it|this|that) take",
        "(?:whats|what is) taking so long", "where are (?:you|we)(?: at)?(?= with )", "where are (?:you|we) up to",
        "what have you (?:done|finished)", "(?:whats|what is) (?:already )?(?:done|finished)", "מה (?:כבר )?(?:עשית|מוכן|גמור)",
        "מה (?:אתה|את) (?:עושה|עושים)", "על מה (?:אתה|את) (?:עובד|עובדת)", "מה הסטטוס", "איפה (?:זה עומד|אתה עומד|את עומדת|אנחנו עומדים)",
        "(?:אתה |את )?(?:כבר )?(?:סיימת|גמרת)", "זה (?:כבר )?(?:מוכן|גמור)", "(?:אתה|את) (?:עוד|עדיין) (?:עובד|עובדת)",
        "(?:מה|כמה) (?:עוד )?נשאר(?: לעשות)?", "(?:עוד )?כמה זמן(?: (?:זה (?:ייקח|יקח)|נשאר))?").joinToString("|") + ")" + AFTER)

    fun asks(speech: String) = questions.matches(Names.words(speech).joinToString(" "))
}
