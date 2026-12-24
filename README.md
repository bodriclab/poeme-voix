# Poème Voix — appli de test de la vérification vocale

Appli Android **séparée** de Poème (paquet `fr.poeme.voix`, s'installe à côté de Poème sans le modifier).
Elle sert uniquement à comparer deux méthodes de reconnaissance pour vérifier une récitation de poème.

Poème ouvert par défaut : **Les Djinns** (Victor Hugo, *Les Orientales*), texte Wikisource, identique à celui de Poème
(la modernisation d'orthographe de Poème ne change rien à ce texte). Autres poèmes disponibles : *Demain, dès l'aube*,
*Chanson d'automne*, *L'Albatros*, *Le Pont Mirabeau*.

## Méthodes

- **A — Android local** : reconnaissance vocale d'Android en fr-FR. Utilise la reconnaissance sur l'appareil si elle est
  disponible (Android 12+), sinon le service de reconnaissance Android, avec `EXTRA_PREFER_OFFLINE`. Rien ne garantit
  que le service ne passe pas par Internet. L'écoute est relancée automatiquement après un silence jusqu'à « Arrêter ».
  Option : suggérer les mots du poème (`EXTRA_BIASING_STRINGS`, Android 13+).
- **B — Vosk local** : modèle `vosk-model-small-fr-0.22` embarqué dans l'APK. Le micro est enregistré par l'appli et
  transcrit entièrement sur le téléphone, sans réseau. Au premier lancement, le modèle est copié dans le stockage de l'appli.

## Comparaison

Les mots reconnus sont alignés sur le poème (casse, ponctuation et accents ignorés, élisions, homophones courants comme
et/est, a/à, ou/où, pluriels muets). Chaque mot du poème est juste, faux (rouge souligné) ou oublié (rouge barré) ;
les mots en trop sont en rouge entre crochets. Sous le poème : méthode, mots justes, faux, oubliés, en trop, durée,
et le texte brut reconnu. Les 12 derniers essais restent enregistrés sur le téléphone ; toucher un essai le réaffiche.

## Construire

```
JAVA_HOME=/chemin/jdk ./gradlew :app:testDebugUnitTest :app:assembleRelease
```

Signature : `key.properties` à la racine (non versionné), même clé que Poème mais autre identifiant d'appli.
