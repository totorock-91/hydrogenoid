# Hydrogenoid — démarrer en 10 minutes (développeurs)

Boîte à rythmes compatible Hydrogen pour Android et PC, une seule base de code.

## 1. Les quatre étages

| Dossier | Langage | Rôle |
|---|---|---|
| `engine/` | C++17 | Moteur audio (sampler, séquenceur, mixeur, export WAV), sortie Oboe (Android) ou miniaudio (PC), pont JNI `jni_bridge.cpp` |
| `core/` | Kotlin Multiplatform | Modèle, formats Hydrogen/MIDI, `app/AppController.kt` (tout l'état de l'appli), journal (`log/`), kits en ligne |
| `ui/` | Compose Multiplatform | Écrans communs Android + PC (`App.kt` en est l'entrée) |
| `androidApp/`, `desktopApp/` | Kotlin | Glue propre à chaque plate-forme (fichiers, MIDI, démarrage), ligne de commande PC |

Règle d'or : le fil audio (`Engine::process`) ne verrouille ni n'alloue jamais ; tout passe par
des files sans verrou (`queues.h`). L'interface appelle seulement `AppController`, jamais le moteur.

## 2. Compiler et lancer

Outils : JDK 21 (avec `JAVA_HOME` défini), SDK Android (plateforme 37.2, NDK 29.0.14206865,
CMake 3.31.6), gcc/CMake/Ninja (et MinGW-w64 pour Windows). La recette exacte d'installation est
dans `.github/workflows/build.yml`.

```sh
./gradlew :desktopApp:run                    # version PC
./gradlew :androidApp:assembleDebug          # APK (adb install -r androidApp/build/outputs/apk/debug/*.apk)
```

## 3. Tester

```sh
./gradlew :core:jvmTest :desktopApp:test     # formats, contrôleur, DR-101 simulée, kits en ligne (serveur local)
cmake -S engine -B build/et -G Ninja -DH2_BUILD_TESTS=ON && cmake --build build/et && build/et/h2engine_tests /tmp
build/et/h2engine_robustness resources/drumkits/TR808EmulationKit/808_Clap.flac   # fichiers abîmés + stress des fils
build/et/h2engine_device                     # sortie audio débranchée (Linux, avec son propre serveur PulseAudio)
./gradlew :desktopApp:test --tests '*ScreenshotTool*' -Ph2.screenshots=/tmp/captures   # captures d'écran sans écran
```

Sous sanitizers : ajouter `-DH2_SANITIZE=address` (ASan + UBSan) ou `-DH2_SANITIZE=thread` (TSan) à
la commande CMake. `HydrogenReferenceTest` rejoue un test fonctionnel d'Hydrogen 1.2.7 (rendu
identique à ±1 à sa référence) : tout changement du moteur doit le garder vert.

Sans JDK (pas de `JAVA_HOME`), CMake ne construit que les tests du moteur, pas la bibliothèque JNI.
La CI GitHub fait tout cela à chaque push, et lance en plus l'APK release dans un émulateur Android 13
(`.github/scripts/android-smoke-test.sh` : démarrage, rotation pendant la lecture, frappes aléatoires,
journal et captures).

## 4. Déboguer avec le journal de session

Chaque lancement écrit un fichier `session-AAAAMMJJ-HHMMSS-mmm.log` (15 gardés) :
PC `~/.local/share/hydrogenoid/logs/`, Android `files/logs/` (menu ☰ › Journal de session ›
**Exporter…** pour le récupérer). Ligne : `date heure  +secondes  NIVEAU  étiquette  message`.

- Écrire : `Log.i("midi", "…")`, `Log.w(tag, msg, exception)`, `Log.e(…)`,
  `Log.d("midi") { "…" }` (construit seulement si le « journal détaillé » est actif).
- Côté C++ : `H2_LOGI("audio", "format %d", x)` (hors fil audio) ; le fil audio compte ses
  problèmes (`EngineStats` : xruns, voix volées, files pleines), relevés toutes les 2 s.
- En direct : `adb logcat -s Hydrogenoid h2engine` (Android) ; `HYDROGENOID_LOG=console` (PC).
- Une session sans ligne « Fin de session » = plantage ou appli tuée : la suivante le signale,
  et les exceptions non interceptées sont écrites avec leur pile d'appels.

## 5. Où toucher quoi

- Nouvelle action utilisateur : une fonction dans `AppController`, un bouton dans `ui/`.
- Nouveau réglage de l'appli : un champ d'`AppState`, sa lecture et son écriture dans
  `core/app/SettingsCodec.kt` (test d'aller-retour dans `SettingsCodecTest`).
- Kits, patterns et chansons en ligne : `core/app/OnlineContent.kt` (appelé par `AppController`).
- Nouveau réglage du moteur : `engine.h` (commande), `jni_bridge.cpp`, `NativeBridge.kt`,
  `AudioEngine.kt`, puis `AppController`.
- MIDI / DR-101 : `core/app/MidiControl.kt` (routage des notes, pads appris, moniteur).
- Formats Hydrogen : `core/format/` ; chaque écart avec Hydrogen est commenté et testé.

## 6. Contribuer

Les prochaines étapes sont dans `docs/feuille-de-route.md`, avec un ticket pour chacune.

Une branche par sujet, des commits courts, `./gradlew :core:jvmTest :desktopApp:test` au vert, une
ligne dans `CHANGELOG.md`. Interface et textes en français. Licence GPLv2+ (comme Hydrogen).

## 7. Publier une version

D'abord, le Java du paquet Windows : s'il existe un
[Temurin 21 plus récent](https://github.com/adoptium/temurin21-binaries/releases), changer
`windowsJreVersion` et `windowsJreSha256` dans `desktopApp/build.gradle.kts`.

```sh
tools/release/set-version.sh 0.8.5   # versionCode : l'actuel + 1, toujours au-dessus de celui de blgms
# CHANGELOG.md : « ## [Non publié] » devient « ## [0.8.5] - AAAA-MM-JJ », puis commit
git tag v0.8.5 && git push <dépôt> v0.8.5
```

Le tag lance `.github/workflows/release.yml` : tests, APK, archives Linux et Windows, guide HTML,
didacticiel PDF, empreintes SHA-256, puis une release **en brouillon** à relire avant de la
publier. L'APK n'est signé que si les secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`,
`ANDROID_KEY_ALIAS` et `ANDROID_KEY_PASSWORD` existent ; sinon il est joint non signé, à signer avec
la clé habituelle (une autre clé empêcherait les mises à jour). Une release déjà publiée n'est
jamais modifiée. Essai sans rien publier : Actions › Release › Run workflow, case « essai ».
