
p='app/src/main/java/fr/poeme/voix/Aligner.kt'
s=open(p).read()
old=s[s.index("        if (pendingExtra.isNotEmpty()) {\n            // mots en trop à la fin"):s.index("        // seconde passe")]
new='''        val tailExtra = pendingExtra.toList()
        pendingExtra.clear()
        var tailStart = endI
        if (tailExtra.isNotEmpty() && endI < n) {
            // mots entendus après le dernier mot aligné : s'ils précèdent des mots du poème non récités,
            // ce sont sans doute ces mots-là, mal dits (« tout meurt » au lieu de « tout dort »)
            var e = 0
            while (e < tailExtra.size && tailStart < n) {
                words[tailStart].state = WordState.WRONG
                words[tailStart].heard.add(tailExtra[e])
                wrong++
                tailStart++
                e++
            }
            if (e < tailExtra.size) placeExtra(tailExtra.subList(e, tailExtra.size), null)
        } else if (tailExtra.isNotEmpty()) {
            placeExtra(tailExtra, null)
        }

'''
s=s.replace(old,new)
old2='''        if (partial) {
            for (p in tailMissing) words[p].state = WordState.PENDING
        }'''
new2='''        for (p in tailStart until n) {
            if (partial) words[p].state = WordState.PENDING
            else { words[p].state = WordState.MISSING; missing++ }
        }'''
assert old2 in s
s=s.replace(old2,new2)
open(p,'w').write(s)
print('ok')
