"""Only for this branch, never merged: takes the fix for a new sentence at the end of the wait out again."""
f='kernel/service/src/inc/fun/joyride/skydive/ServerModel.kt'; s=open(f).read()
for a,b in [('{ owner.unsettled }, {','::saying, {'),
 ('withTimeoutOrNull(UNHEARD_MS) { while (owner.unsettled) delay(BETWEEN_MS) }\n','withTimeoutOrNull(UNHEARD_MS) { while (saying()) delay(BETWEEN_MS) } ?: run { unheard = owner.talked }\n'),
 ('    private fun String.since(reason','    private var unheard = -1\n    private fun saying() = (spoke || owner.unsettled) && owner.talked != unheard\n    private fun String.since(reason')]:
    assert s.count(a)==1,(s.count(a),a); s=s.replace(a,b)
open(f,'w').write(s)
