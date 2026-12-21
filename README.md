# Hydrogenoid

Boîte à rythmes compatible [Hydrogen](https://github.com/hydrogen-music/hydrogen) pour
**Android** et **PC** (Linux, Windows), avec une interface tactile.

- Kits **.h2drumkit** d'Hydrogen (WAV, FLAC, OGG, AIFF ; couches de vélocité, tour de rôle,
  aléatoire), import de dossiers et d'archives .zip, export .h2drumkit.
- **Séquenceur de patterns** (signatures, résolutions jusqu'au 1/64 et triolets, vélocité,
  panoramique, avance/retard, probabilité, longueur, hauteur par note) et **mode chanson**
  (séquence, patterns empilés, timeline de tempo, boucle).
- Lecture et écriture des **.h2song** (Hydrogen 0.9 à 2.0 en lecture, format 1.2.7 en écriture,
  aller-retour sans perte) et des **.h2pattern** ; import et export **MIDI** standard.
- **Éditeur d'échantillon** comme celui d'Hydrogen : début, fin, boucles (avant, arrière,
  aller-retour), enveloppes de volume et de panoramique, relus et joués comme dans Hydrogen.
- **Mixeur** : volume, panoramique, mute/solo, vu-mètres, **compresseur et réverb par piste**,
  maître avec limiteur, swing et humanisation.
- Pads 4×4 multitouche, **enregistrement en direct** (calé sur la grille ou au tick près), entrée
  **MIDI** et **synchro d'horloge MIDI**.
- **Swissonic DR-101 comme contrôleur** (USB) : connexion automatique au branchement, pads
  appris dans l'ordre de l'écran quelle que soit leur note, actions de pilotage (lecture,
  enregistrement, tap tempo, patterns), moniteur MIDI.
- **Kits en ligne** : la liste publiée sur hydrogen-music.org, téléchargement vérifié (SHA-256)
  et installation en un geste ; **patterns et chansons en ligne** de la bibliothèque partagée
  d'Hydrogen (283 patterns, 26 chansons).
- **Enregistrement d'une prise** : décompte calé à l'échantillon près ; sur Android, lecture qui
  continue écran éteint ; latence affichée et réglable (Préférences).
- **Export WAV** stéréo 44,1/48 kHz, 16 bits (et pistes séparées aux noms courts), au format
  d'import du TASCAM DP-008EX.
- **Journal de session** (un fichier par lancement, plantages compris), consultable et exportable
  depuis l'appli pour analyser une session après coup.

Le moteur audio (C++) reproduit le sampler d'Hydrogen 1.2 (enveloppe ADSR, filtre résonant,
loi de panoramique, sélection des couches, humanisation, swing, lead/lag, groupes
d'étouffement, stop notes, automation de vélocité) ; il est sans verrou dans le fil audio et
précis à l'échantillon. Le test fonctionnel d'Hydrogen sur l'automation de vélocité passe à
l'identique : même longueur et chaque échantillon à ±1 du rendu de référence d'Hydrogen.

Guide d'utilisation : [docs/guide-utilisateur.md](docs/guide-utilisateur.md).
Pour contribuer : [docs/didacticiel-developpeur.md](docs/didacticiel-developpeur.md) (démarrer en 10 minutes,
aussi en [PDF](docs/didacticiel-developpeur.pdf)). Historique du projet et des décisions :
[docs/historique.md](docs/historique.md) ; changements par version : [CHANGELOG.md](CHANGELOG.md) ;
prochaines étapes : [docs/feuille-de-route.md](docs/feuille-de-route.md).

## Télécharger

Les versions prêtes à installer (APK Android, archives portables Linux et Windows, guide, démo)
sont dans les [releases](../../releases), de la 0.2.0 à la dernière version.

| Téléphone | Pads de la DR-101 | PC |
|---|---|---|
| ![Éditeur de pattern sur téléphone](docs/captures/telephone-pattern.png) | ![Réglage des pads de la DR-101](docs/captures/telephone-pads-dr101.png) | ![Chanson et pattern sur PC](docs/captures/pc-chanson-pattern.png) |

Autres captures : [docs/captures/](docs/captures/).

## Architecture

| Dossier | Contenu |
|---|---|
| `engine/` | Moteur audio C++17 partagé : sampler, séquenceur, mixeur, effets, export WAV, JNI ; sortie **Oboe** (Android) ou **miniaudio** (PC). Tests : `engine/tests`. |
| `core/` | Kotlin Multiplatform (Android + JVM) : modèle, formats Hydrogen et MIDI, archives, contrôleur d'application (annuler/rétablir, synchro du moteur, imports/exports, MIDI et DR-101), journal de session, kits en ligne. |
| `ui/` | Interface Compose Multiplatform commune (pattern, chanson, pads, mixeur, kits). |
| `androidApp/` | Application Android (SAF, MIDI USB, kits fournis). |
| `desktopApp/` | Application PC (Linux/Windows), ligne de commande, paquets portables. |
| `resources/drumkits/` | Kits fournis : GMRockKit et TR808EmulationKit (GPL, repris d'Hydrogen). |

## Construction

Prérequis : JDK 21 (`JAVA_HOME` défini), SDK Android (plateforme 37.2, build-tools 36.1, NDK 29.0.14206865,
CMake 3.31.6), et pour le PC : gcc/g++, CMake, Ninja (MinGW-w64 pour la DLL Windows).

```sh
./gradlew :androidApp:assembleDebug            # APK de debug
./gradlew :androidApp:assembleRelease          # APK signé (si keystore.properties existe)
./gradlew :desktopApp:run                      # lancer la version PC
./gradlew :desktopApp:packageLinuxPortable     # build/dist/Hydrogenoid-<v>-linux-x64.tar.gz
./gradlew :desktopApp:packageWindowsPortable   # build/dist/Hydrogenoid-<v>-windows-x64.zip
```

Signature release : créer `keystore.properties` à la racine (non versionné) avec `storeFile`,
`storePassword`, `keyAlias`, `keyPassword`.

Ligne de commande (PC) :

```sh
Hydrogenoid --selftest
Hydrogenoid --render chanson.h2song SORTIE.wav --rate 44100 --tail 3   # 16 bits, mode chanson par défaut
Hydrogenoid --to-midi chanson.h2song sortie.mid
Hydrogenoid --kits-en-ligne                                           # kits publiés sur hydrogen-music.org
Hydrogenoid --installer-kit "Boss DR-110"                             # téléchargement vérifié + installation
```

## Tests

```sh
./gradlew :core:jvmTest          # formats Hydrogen (fichiers de test d'Hydrogen 0.9.3 → 2.0), MIDI, archives
./gradlew :desktopApp:test       # Kotlin → JNI → C++ : démos d'Hydrogen, contrôleur, DR-101 simulée, kits en ligne (serveur local)
cmake -S engine -B build/engine -G Ninja -DH2_BUILD_TESTS=ON && cmake --build build/engine \
  && build/engine/h2engine_tests /tmp resources/drumkits/TR808EmulationKit/808_Clap.flac
```

Captures d'écran hors ligne (téléphone et PC) :
`./gradlew :desktopApp:test --tests '*ScreenshotTool*' -Ph2.screenshots=/chemin/dossier`.

## Licence

GPLv2 ou (à votre option) toute version ultérieure — comme Hydrogen. Voir [LICENSE](LICENSE).
Bibliothèques tierces incluses : miniaudio, dr_wav, dr_flac (domaine public / MIT-0),
stb_vorbis (domaine public / MIT), Oboe (Apache 2.0). Kits fournis : GPL (projet Hydrogen).
