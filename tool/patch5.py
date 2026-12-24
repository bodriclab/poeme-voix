
p='app/src/main/java/fr/poeme/voix/MainActivity.kt'
s=open(p).read()
s=s.replace('''        actionButton = Button(this).apply {\n            text = "Commencer la récitation"''','''        actionButton = Button(this).apply {\n            isAllCaps = false\n            text = "Commencer la récitation"''')
s=s.replace('''        renderWords(sb, words, null, partial = true)\n        poemView.text = sb\n    }''','''        for (w in words) w.state = WordState.CORRECT\n        renderWords(sb, words, null, partial = true)\n        poemView.text = sb\n    }''')
s=s.replace('''            text = "Effacer les essais"\n            textSize = 14f''','''            text = "Effacer les essais"\n            isAllCaps = false\n            textSize = 14f''')
open(p,'w').write(s)
print(s.count('isAllCaps'), 'plain fixed:', 'w.state = WordState.CORRECT' in s)
