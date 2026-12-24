
p='app/src/main/java/fr/poeme/voix/MainActivity.kt'
s=open(p).read()
s=s.replace('''    override fun onPause() {''','''    override fun onNewIntent(intent: android.content.Intent) {\n        super.onNewIntent(intent)\n        handleDemo(intent)\n    }\n\n    override fun onPause() {''',1)
open(p,'w').write(s)
print('onNewIntent' in s)
