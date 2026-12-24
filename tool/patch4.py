
p='app/build.gradle.kts'
s=open(p).read()
s=s.replace('''        release {''','''        debug {
            // x86_64 en plus, pour les essais sur l'émulateur
            ndk { abiFilters += listOf("x86_64") }
        }
        release {''',1)
open(p,'w').write(s)
print('ok')
