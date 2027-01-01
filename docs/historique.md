# Historique du projet

Journal chronologique des demandes, décisions et actions (le plus récent en bas).
Les changements du logiciel lui-même sont dans [CHANGELOG.md](../CHANGELOG.md) ;
les versions prêtes à installer sont dans les [releases](https://github.com/totorock-91/hydrogenoid/releases)
(« Partage/ », cité plus bas : un dossier local, hors du dépôt).

---

## 2026-12-20 — Session 1 : cadrage

### Demande initiale

> J'aimerais bien une app android qui fonctionnerait sur le modèle du logiciel Hydrogen
> dispo sur Linux/Windows, import de fichiers .h2drumkit, séquenceur de patterns et
> assemblage de songs, prise en compte des vélocités, fonctionnalités d'import/export de
> fichiers .h2song et de fichiers midi, mixeur, compresseur et réverb individuels pour
> chaque piste, interface similaire au logiciel d'origine mais avec des adaptations pour
> le tactile sur smartphone. j'ai le apk avec un moteur pour l'import de fichiers, la
> lecture de sons avec vélocités et le mixer, et je réflechis pour commencer à travailler
> sur le séquenceur. Je veux faire un nouveau logiciel qui tourne comme hydrogen avec ses
> différentes fonctionnalités à jour, mais aussi avoir un apk pour Android, et sinon j'ai
> une boîte à rythme swissonic DR101, le but c'est de sortir une piste de batterie en
> stéréo sur mon enregistreur multipiste. […] les repos sont :
> https://github.com/blgms/hydrogenoid et https://github.com/hydrogen-music/hydrogen,
> enregistre tout l'historique et le changelog dans deux fichiers distincts et fais moi
> les livrables au propre dans un dossier "Partage"

### Exploration de l'existant

**Dépôt `blgms/hydrogenoid`** (7 commits, tous du 20/12/2026, faits avec l'agent Mistral Vibe) :

| Version | Commit | Contenu |
|---|---|---|
| 0.1.0 | `73419c4` | Lot 0 : socle (licence GPLv2+, cadrage, Gradle, CI GitHub Actions) |
| 0.2.0 | `5a39274` | Lot 1 : moteur Oboe C++, lecture des kits Hydrogen, pads vélocité, mixer |
| 0.2.0 | `25cf484` | CI : installation explicite du SDK, APK publié en artefact |
| 0.2.1 | `9eb4c01` | Import de kits : URI tolérantes (Waydroid), import d'archive `.zip` |
| 0.2.2 | `aeb1e26` | Import `.h2drumkit` (tar.gz pax/GNU), détection par contenu |
| 0.2.3 | `0b39eb9` | Correctif crash du mixer (valeurs alignées sur la grille des sliders) |
| 0.2.3 | `ff55671` | Fusion de la PR #1 dans `main` |

Architecture : Kotlin (une activité, vues XML) + moteur natif C++/Oboe via JNI, ~1 560 lignes.
Limites connues : WAV uniquement (pas de FLAC), réglages du mixer non sauvegardés, pas de séquenceur.

Points techniques relevés dans le moteur, à corriger avant d'y brancher un séquenceur :

- un mutex est pris dans le callback audio temps réel (risque de craquements) ;
- les samples stéréo sont convertis en mono ;
- les notes sont déclenchées depuis le thread de l'interface, sans précision à l'échantillon ;
- les voix sont volées sans fondu (clics possibles) ;
- recharger un kit pendant qu'une voix joue peut faire lire de la mémoire libérée (crash possible) ;
- le panoramique des kits au format Hydrogen 1.2 (`<pan>`) n'est pas lu, seul l'ancien `pan_L`/`pan_R` l'est.

**Hydrogen** : dernière version stable 1.2.7 ; la branche `master` est en 2.0.0-pre-alpha
(patterns indépendants du kit via des « types d'instruments », moteur headless, plugins
LV2/CLAP/VST3). Environ 101 000 lignes de C++/Qt pour le cœur et 98 000 pour l'interface.
Le dépôt contient des kits (GMRockKit, TR808EmulationKit) et des morceaux de démo
utilisables pour les tests de compatibilité.

**Swissonic DR-101** (d'après la fiche Thomann et le manuel) :

- sortie ligne jack 6,35 mm **stéréo** asymétrique, sortie casque 3,5 mm ;
- USB-C : **MIDI OUT + audio OUT** vers un ordinateur ; **pas de MIDI IN**, pas de prise DIN ;
- 16 pads sensibles à la vélocité, canal MIDI des pads réglable, note de chaque pad
  personnalisable (« User Map ») ;
- synchronisation par horloge MIDI non documentée ; pas d'import de samples.

Conséquence : l'application ne peut pas piloter la DR-101, mais la DR-101 peut servir de
contrôleur à pads pour l'application (USB-C, en OTG sur un téléphone).

**Poste de travail** : Bazzite 45 (Fedora Kinoite, système immuable), 16 cœurs, 62 Go de
RAM, 74 Go libres. Disponibles : git, python3, podman, distrobox, brew. Absents : JDK,
SDK/NDK Android, CMake, compilateur C++. Waydroid est installé mais pas initialisé ;
Hydrogen n'est pas installé.

### Questions posées avant de commencer

1. Base technique du nouveau logiciel (PC + Android).
2. Rôle de la DR-101 (contrôleur à pads, synchro, aucun).
3. Méthode de sortie de la piste stéréo vers l'enregistreur multipiste (export WAV,
   sortie directe, les deux) et modèle de l'enregistreur.
4. Installation des outils de compilation et façon de travailler avec Git/GitHub.

### Réponses et décisions (2026-12-20)

| Sujet | Décision |
|---|---|
| Base technique | **Étendre hydrogenoid** : Kotlin Multiplatform + Compose (une interface pour Android et PC), moteur audio C++ commun (Oboe sur Android, miniaudio sur PC). On garde l'import de kits, les vélocités et le mixer existants, et on corrige les défauts temps réel du moteur. |
| Rôle de la DR-101 | **Contrôleur à pads** (jouer/enregistrer avec ses 16 pads via USB-C) **et synchro tempo** (suivre son horloge MIDI si elle en émet une — à tester). |
| Sortie vers l'enregistreur | **Les deux** : export WAV stéréo hors temps réel pour les prises définitives, et sortie audio directe pour répéter et jouer en live. Modèle de l'enregistreur non précisé : formats 44,1/48 kHz et 16/24 bits proposés au choix. |
| Façon de travailler | **Installation locale** de JDK 17 et du SDK/NDK Android dans le dossier personnel (système non modifié), clone de hydrogenoid dans le dossier de travail, commits locaux ; l'envoi vers GitHub (push) se fait de ton côté. |

Choix par défaut retenus sans question (modifiables) :

- licence **GPLv2+** conservée, compatible avec Hydrogen : on peut s'inspirer de sa logique
  (formats, swing, humanisation) en citant la source ;
- compatibilité visée : **lire** les fichiers Hydrogen 0.9.x à 2.0, **écrire** des `.h2song`
  lisibles par Hydrogen 1.2.x (version stable) ;
- les réglages propres à Hydrogenoid (compresseur, réverb par piste) sont rangés dans des
  balises supplémentaires que Hydrogen ignore.

### Mise en place de l'atelier (2026-12-20)

- Installé dans le dossier personnel : JDK Temurin 21 (`~/.jdks`, au lieu du 17 annoncé :
  version LTS plus récente, compatible), SDK Android (`~/Android/Sdk` : plateformes 36/37.0/37.2,
  build-tools 36.1, NDK r29, CMake 3.31.6). Google a remplacé `sdkmanager` par l'« Android CLI » :
  utilisé avec `--no-metrics` (pas de télémétrie).
- Conteneur distrobox `h2dev` (Ubuntu 24.04) pour les compilateurs C++ : gcc 13, MinGW-w64
  (DLL Windows), CMake, Ninja. Les compilations Gradle tournent dans ce conteneur.
- Versions retenues : Gradle 9.8.1, AGP 9.4.1, Kotlin 2.5.0, Compose Multiplatform 1.13.0
  (Kotlin 2.5.0 ne supporte pas encore AGP 9.5). Les bibliothèques AndroidX récentes imposent
  `compileSdk` 37.2 (cible `targetSdk` 36).
- Dépôt cloné dans `hydrogenoid/`, branche `refonte-multiplateforme`. Identité git locale :
  `blgms <89410519+blgms@users.noreply.github.com>` (celle déjà présente dans l'historique public
  du dépôt), commits co-signés Claude.

### Étape 1 — socle multiplateforme et moteur audio (commit `28cf6b6`)

- Architecture : modules `core` (Kotlin commun Android + PC, avec accès au JDK), `ui` (Compose
  commun), `androidApp`, `desktopApp`, et `engine/` (C++ partagé).
- Moteur C++ réécrit : fidèle au sampler d'Hydrogen 1.2.7 (enveloppe ADSR, filtre résonant,
  loi de panoramique, sélection des couches, humanisation, swing, lead/lag, probabilité, groupes
  d'étouffement, stop notes, timeline de tempo), sans verrou dans le thread audio ; compresseur et
  réverb par piste ; export WAV avec pistes séparées ; entrée MIDI et synchro d'horloge.
- Bibliothèques intégrées : miniaudio 0.11.26, dr_wav 0.14.7, dr_flac 0.13.5, stb_vorbis 1.25.
- Écart volontaire avec Hydrogen : le swing n'est pas plafonné à 2000 trames (Hydrogen le
  sature aux tempos lents) ; le reste du timing est identique.
- Tests du moteur : 38 vérifications, toutes au vert (timing à l'échantillon près, swing,
  lead/lag, timeline, couches, groupes d'étouffement, compresseur, réverb, WAV, FLAC, export).

### Précision reçue en cours de route (2026-12-20)

- Téléphone : **Xiaomi Redmi Note 10 5G**, Android 13 (de mémoire) — SoC MediaTek Dimensity 700
  (arm64-v8a), prise casque 3,5 mm (sortie directe vers l'enregistreur possible), USB-C avec OTG
  (pour brancher la DR-101 en MIDI).
- Conséquences prises en compte : sortie audio AAudio via Oboe, APK arm64 inclus, sélecteurs de
  fichiers Android (pas de permission de stockage nécessaire sur Android 13), écran maintenu allumé
  pendant la lecture (MIUI coupe agressivement les applications en arrière-plan).

### Étape 2 — cœur Kotlin : modèle, formats, contrôleur (commit `f3c7cf7`)

- Lecteur/écrivain XML maison, modèle immuable calqué sur Hydrogen 1.2.
- `.h2song`, `drumkit.xml`, `.h2pattern` : lecture 0.9.3 → 2.0, écriture 1.2.7. Vérifié sur
  18 chansons de test d'Hydrogen (toutes les versions) : lecture complète et aller-retour sans
  perte. Deux écarts trouvés par les tests puis corrigés : arrondi du panoramique converti,
  champ `type` (Hydrogen 2.0) non réécrit.
- Le schéma XSD des kits Hydrogen interdit `pan` et `pan_L/pan_R` ensemble : on écrit
  `pan_L/pan_R` comme Hydrogen 1.2.7 (conversion sans perte).
- MIDI : export (192 TPQN, canal 10, comme Hydrogen), import par mesures ; archives
  `.h2drumkit` (y compris un nom de kit en Unicode) en lecture et en création.
- Contrôleur commun Android/PC : annuler/rétablir, synchro du moteur, enregistrement live,
  MIDI learn, sauvegarde automatique, imports/exports.
- Intégration des kits GMRockKit (11 Mo) et TR808EmulationKit (GPL, repris d'Hydrogen) et
  d'une sélection de fichiers de test d'Hydrogen (2,5 Mo, GPL).
- 13 tests de formats au vert.

### Étape 3 — interface et version PC (commit `cac8ddb`)

- Interface Compose commune : éditeur de pattern (grille + règle des propriétés), éditeur de
  chanson, pads 4×4, mixeur avec effets par piste, écran kits/instruments, dialogues (export
  audio, MIDI et synchro, propriétés, ouverture).
- Couleurs du thème par défaut d'Hydrogen 1.2 ; disposition « chanson au-dessus du pattern »
  sur grand écran ; barre de transport sur deux lignes sur téléphone.
- Vérification visuelle par rendu hors écran (téléphone 393×873 dp en portrait et paysage, PC
  1280×820) : corrections faites — notes du premier temps coupées, règle trop haute en
  paysage, tranche maître et interrupteurs peu contrastés, libellés tronqués.
- Test d'intégration Kotlin → JNI → C++ : la démo « GM kit demo #1 » d'Hydrogen est rendue
  hors temps réel à la bonne durée (± 1 trame), en < 0,25 s pour 23 s de musique.

### Étape 4 — Android, paquets PC, ligne de commande (commit `a8b6254`)

- Android : sélecteurs de documents (aucune permission), MIDI USB via MidiManager avec analyse
  du flux (statut courant, temps réel), kits et démo copiés au premier lancement, écran allumé
  en lecture, icône, APK release signé par une clé de projet (rangée dans `signature/`, hors
  dépôt et hors Partage).
- Ancien module `app/` supprimé (code d'archives repris dans `core`).
- Paquets PC : archive portable Linux (JRE inclus, `installer.sh`) et ZIP portable Windows
  (JRE Temurin pour Windows + DLL compilée par MinGW). Autotest OK sur Bazzite et sous Wine
  (le premier essai sous Wine a planté dans Wine lui-même, à l'énumération réseau de
  `File.createTempFile` ; contourné dans l'autotest).
- Ligne de commande : `--selftest`, `--render`, `--to-midi`.
- Tests : contrôleur (édition, annulation, export WAV exact, MIDI aller-retour), ouverture
  réelle de la sortie audio du PC (PulseAudio, casque PRO X 2, 48 kHz), synchro d'horloge MIDI
  simulée à 120 BPM et notes MIDI (moteur : 46 vérifications).

### Étape 5 — documentation, démo, CI (commits `5b6251d`, `ea419f2`)

- Guide d'utilisation en français (`docs/guide-utilisateur.md`), README, cadrage mis à jour.
- Chanson « Démo Hydrogenoid » (GMRockKit, 13 mesures, crash empilé, compresseur sur la grosse
  caisse, réverb sur la caisse claire) ; rendu : 28 s, crête −1,4 dBFS.
- CI GitHub réécrite (APK + tests du cœur ; tests du moteur + paquets PC) — non exécutée ici.
- CHANGELOG 0.3.0.

### Bilan de la session 1

- Branche `refonte-multiplateforme` : 6 commits au-dessus de `main`, à pousser de ton côté
  (`git push -u origin refonte-multiplateforme`).
- Tests au vert : 13 (formats) + 10 (intégration PC) + 46 vérifications du moteur C++.
- Livrables dans `Partage/` : APK, archive Linux, ZIP Windows, guide, démo (.h2song + .wav),
  captures d'écran, sommes de contrôle.
- Non testé faute d'appareil : l'APK sur un vrai téléphone (pas d'émulateur possible sans
  KVM ; Waydroid non initialisé), la DR-101 réelle (MIDI USB et horloge), Windows natif.
- Questions en suspens : modèle de l'enregistreur multipiste ; la DR-101 émet-elle une
  horloge MIDI ?

---

## 2026-12-20 — Session 2 : DR-101 contrôleur, DP-008EX, journal, kits en ligne (0.4.0)

### Réponses reçues aux questions en suspens

> - Tascam DP-008ex mais en vrai on s'en fout parce que ça enregistre un signal analogique via des
>   combo xlr/jack, donc pas d'export spécifique autre que wav s'il y a lieu (mais si tu veux te
>   faire chier donne le choix de la fréquence d'échantillonnage, max 48KHz, défaut 44.1KHz, et 16bits)
> - je crois pas que la DR101 envoie d'horloge midi, en vrai j'ai pas du tout réfléchi à l'utiliser
>   comme contrôleur de l'application, tu peux le faire ?

### Demandes ajoutées en cours de session

> enfin, fais une petite documentation en quelques lignes pour transmettre un petit didacticiel au
> développeur que je veux aider et ajoute un système de logging de l'app pour que l'on puisse
> review et debug les sessions par la suite

> et ajoute la possibilité de charger directement depuis internet les kits dont les liens sont
> publiés sur le site web du logiciel hydrogen-music

### Recherches

**TASCAM DP-008EX** (manuel, pages 42-44, 75-80, 87) :

- import de piste : WAV **44,1 kHz / 16 bits** mono ou stéréo seulement (les autres fréquences ne
  sont même pas listées), nom de **8 caractères au plus** (lettres et chiffres), fichier copié dans
  le dossier **WAVE** de la partition FAT de la carte SD (USB 2.0 « mass storage », en mode MULTI
  TRACK), pistes de destination vides (une paire pour un fichier stéréo) ;
- entrées A et B : XLR symétrique (−8 dBu) ou jack 6,35 mm asymétrique (−10 dBV, max +6 dBV) ;
  deux pistes enregistrées à la fois au plus, une entrée par piste.

**Swissonic DR-101** (manuel Thomann, pages 9-34) : seuls les pads sont décrits en MIDI (MIDI Out
Map « Type-1 » à « Type-6 », Type-1 par défaut, ou « User Map » note par note, MIDI Out CH 0-16) ;
**aucune mention d'horloge, de Start/Stop, de CC, de changement de programme ni d'entrée MIDI** ;
alimentation par l'USB-C (5 V, 1 A) ou 4 piles AA. Table des notes du Type-1 non publiée.

**Kits en ligne d'Hydrogen** :

- Hydrogen 2.0 lit `http://hydrogen-music.org/feeds/index.json` (52 kits avec adresse, taille,
  empreinte SHA-256, licence, nombre d'instruments ; plus un dépôt GitHub de patterns et de
  chansons, non demandé ici), Hydrogen 0.9 à 1.2 l'ancien `feeds/drumkit_list.php` (XML) ;
- kits hébergés sur SourceForge (39, HTTPS avec redirections vers un miroir), hydro.smoors.de (12)
  et orangetreesamples.com (1) ; **hydrogen-music.org et hydro.smoors.de n'ont pas de certificat
  HTTPS valide** (Hydrogen les lit en HTTP) ;
- l'index contient un échappement JSON invalide (`\&`), une adresse avec espace et un nom mal
  encodé (« MaurÃ­cio ») : le lecteur les tolère ;
- vérifié : l'empreinte publiée pour Boss DR-110 correspond au fichier téléchargé.

### Décisions (choix par défaut, modifiables)

| Sujet | Décision |
|---|---|
| Export | 44,1 kHz (défaut) ou 48 kHz, 16 bits seulement dans l'interface ; nom proposé de 8 caractères ; pistes séparées `01KICK.WAV` + `PISTES.TXT` ; anciens réglages 48 kHz / 24 bits remplacés une fois. La ligne de commande garde 24/32 bits en option. |
| DR-101 | Connexion automatique au branchement (par nom, désactivable) ; **apprentissage des 16 pads** dans l'ordre de l'écran Pads, quelle que soit la carte de notes de la DR-101 ; sinon règle d'Hydrogen (note de l'instrument) ; **actions de pad** pour piloter l'appli ; **moniteur MIDI** avec détection d'horloge pour vérifier sur l'appareil. |
| Journal | Un fichier par lancement (15 gardés, 2 Mo max chacun), écriture immédiate (survit aux plantages), marqueur de fin de session, capture des exceptions, journal natif du moteur et compteurs du fil audio, écran et export ; rien n'est envoyé automatiquement. |
| Kits en ligne | Index JSON d'Hydrogen 2.0, repli sur l'XML ; HTTPS dès que l'hôte le permet ; HTTP non chiffré autorisé sur Android seulement pour hydrogen-music.org et smoors.de ; taille et SHA-256 vérifiés avant installation ; confirmation au-delà de 50 Mo. |
| Didacticiel | Une page (`docs/didacticiel-developpeur.md`) : architecture, compilation, tests, débogage avec le journal, où modifier quoi. |

### Réalisation (commit `33dd62b`)

- **Moteur C++** (version 4) : file de messages pour le journal (`log.h`, logcat sur Android),
  compteurs du fil audio (voix volées, files pleines, crête CPU), décrochages (xruns) d'Oboe,
  description complète du flux audio à l'ouverture, réouvertures, échantillons illisibles, bilan
  mémoire des kits, début/fin/erreurs d'export ; chaînes UTF-8 converties sans risque vers Java ;
  pistes séparées aux noms courts.
- **Cœur Kotlin** : `Log` + `SessionLog`, `MidiControl.kt` (routage des notes, pads appris,
  actions, moniteur), `OnlineKits.kt` + `HttpOnlineKits.kt`, lecteur JSON tolérant ; contrôleur :
  connexion à chaud, apprentissage, actions, journalisation des événements, kits en ligne.
- **Android** : permission Internet, règle réseau, détails USB des périphériques MIDI dans le
  journal (identifiants, ports), cycle de vie (arrière-plan, mémoire) ; **PC** : identifiants
  MIDI stables, détection des branchements par sondage (2 s), journal dans `~/.local/share/hydrogenoid/logs`.
- **Interface** : « MIDI et DR-101 » (moniteur), « Pads de la DR-101 » (grille 4×4, apprentissage,
  actions), écran Pads (numéros, clignotement des frappes reçues, actions, bouton DR-101),
  « Kits en ligne », « Journal de session », export simplifié avec conseils pour le DP-008EX.
- Relecture : un défaut trouvé et corrigé avant livraison (un pad pouvait rester allumé si une
  autre frappe arrivait dans les 150 ms).

### Vérifications

- Tests : moteur 53 vérifications, cœur 21 tests (dont index réel d'Hydrogen, routage, journal),
  PC 13 tests (dont **DR-101 simulée** : branchement, apprentissage, page 17–18, action, rebranchement ;
  **serveur HTTP local** : redirection, empreinte, installation, empreinte fausse refusée).
- Réseau réel depuis ce PC : liste des 52 kits lue ; **Boss DR-110** (SourceForge, HTTPS +
  redirections) et **Denon CRB-90** (hydro.smoors.de, HTTP, nom avec espace) téléchargés, vérifiés
  et installés.
- Autotest de l'archive Linux et de la version Windows sous Wine : OK (moteur version 4, rendu).
- APK 0.4.0 signé avec la même clé que la 0.3.0 (empreinte 94:72:ED:4C…) : mise à jour en place.
- Captures d'écran téléphone et PC contrôlées (grille des pads corrigée, journal compacté).

### Livrables (dossier Partage, 0.3.0 remplacée)

APK + ZIP, archive Linux, ZIP Windows, guide (md + html), **didacticiel développeur** (md + html),
démo `DEMOHYDR.WAV` (44,1 kHz / 16 bits, prête pour le DP-008EX), 17 captures, CHANGELOG,
LISEZMOI, SHA256SUMS.

### Bilan de la session 2

- Branche `refonte-multiplateforme` : 7 commits au-dessus de `main`, non poussés.
- Non testé faute de matériel : téléphone réel, DR-101 réelle (notes du Type-1, alimentation en
  OTG, horloge), import réel sur le DP-008EX, Windows natif.
- Point à confirmer : les commits sont signés « blgms » (identité reprise de l'historique du dépôt) ;
  si blgms est le développeur aidé et non l'utilisateur, il faudra changer l'auteur avant de pousser.

---

## 2026-12-21 — Identité des commits

> tlg pour moi … mets totorock-91 comme auteur

L'utilisateur n'est pas `blgms` (le développeur qu'il aide). Les 7 commits de la branche
`refonte-multiplateforme` ont été réattribués à **`totorock-91`**, avec l'adresse « noreply » de
GitHub choisie par l'utilisateur (`190644484+totorock-91@users.noreply.github.com`, numéro de
compte lu sur l'API publique de GitHub). Contenu et dates inchangés, `main` intact ; l'identité
locale du dépôt est réglée sur `totorock-91` pour les prochains commits.

| Ancien | Nouveau | Commit |
|---|---|---|
| `28cf6b6` | `412424e` | Socle multiplateforme et nouveau moteur audio C++ |
| `f3c7cf7` | `5bcac3f` | Cœur Kotlin : modèle, formats, contrôleur |
| `cac8ddb` | `fa7f199` | Interface Compose commune et application PC |
| `a8b6254` | `34c3541` | Application Android, paquets PC, ligne de commande |
| `5b6251d` | `052ffb3` | Documentation, démo, CI |
| `ea419f2` | `204052c` | Changelog 0.3.0 |
| `33dd62b` | `4ce3fc5` | 0.4.0 : DR-101 contrôleur, DP-008EX, kits en ligne, journal |

Les identifiants cités plus haut dans ce journal sont les anciens.

### Didacticiel en PDF (2026-12-21)

> et fais la doc didacticiel en pdf

`Partage/Didacticiel-developpeur.pdf` (A4, 2 pages) produit depuis la même source
`docs/didacticiel-developpeur.md` (ReportLab, polices Noto avec repli symboles pour « ☰ ») : tableaux,
blocs de commandes recoupés proprement (commentaire au-dessus, suite de ligne après `&&`),
métadonnées et pied de page. Rendu vérifié page par page ; LISEZMOI et SHA256SUMS mis à jour.

---

## 2026-12-21 — Revue finale avant publication

> fais une dernière revue de tout le projet pour t'assurer que tout est à jour et que tout
> fonctionne, puis on va se connecter à git avec mon compte pour fork et commit tout ce qui a été
> fait pour aider au projet de blgms

Vérifications :

- dépôt propre, aucune donnée personnelle, chemin local ni secret dans les fichiers suivis (la clé de
  signature et `keystore.properties` restent hors dépôt) ; seul gros fichier : `miniaudio.h` (4 Mo) ;
- versions cohérentes : 0.4.0 partout (Android code 7, PC, CHANGELOG), moteur natif version 4 ;
- **clone propre** de la branche : APK de debug, archive Linux et tous les tests construits et au vert ;
- relance complète : tests du cœur (21) et du PC (13) réexécutés, moteur 53 vérifications, autotests
  Linux et Windows (Wine) OK, APK release signé avec la clé du projet.

Corrections (commit `e78577f`, signé `totorock-91`) :

- la compilation des tests du moteur échouait sans `JAVA_HOME` (« jni.h » introuvable) : CMake
  cherche maintenant aussi le JDK via FindJNI et, sans JDK, construit quand même les tests avec un
  message clair ;
- le guide disait « testé pour un Redmi Note 10 5G » alors que l'APK n'y a pas encore tourné :
  reformulé ; didacticiel et README précisent `JAVA_HOME`.

Partage mis à jour depuis ce commit (binaires reconstruits, guide, didacticiel md/html/pdf,
CHANGELOG, SHA256SUMS). Branche : 8 commits au-dessus de `main`, prête à être publiée.

### Publication sur GitHub (2026-12-21)

- Outil `gh` 2.108.0 installé avec Homebrew ; connexion faite par l'utilisateur
  (`gh auth login --web --scopes workflow`, le droit `workflow` est nécessaire car la branche modifie
  la CI) ; `gh auth setup-git` déclare `gh` comme assistant d'identification de git (configuration globale).
- Fork créé : **https://github.com/totorock-91/hydrogenoid** (public, branche par défaut seulement),
  ajouté au dépôt local comme remote `fork` ; `origin` reste `blgms/hydrogenoid`.
- Branche `refonte-multiplateforme` poussée sur le fork (tête `e78577f`, identique en local) ; GitHub
  rattache les 8 commits au compte `totorock-91`.
- La CI « Build » s'est lancée au push : première exécution réelle de la CI écrite en session 1.
- Pull request vers `blgms/hydrogenoid` : pas encore ouverte, en attente de l'accord de l'utilisateur.
- CI « Build » du fork : **réussie** du premier coup (APK Android + tests du cœur ; tests du moteur,
  tests PC et paquets Linux/Windows). Seuls avertissements : versions d'actions GitHub en fin de vie
  (`actions/checkout@v4`, `actions/setup-java@v4`, `actions/upload-artifact@v4` sur Node.js 20).
- **Pull request ouverte** avec l'accord de l'utilisateur : https://github.com/blgms/hydrogenoid/pull/3
  (`totorock-91:refonte-multiplateforme` → `blgms:main`, 8 commits, description en français, sans
  mention nominative).
- À signaler : blgms a sa propre PR #2 ouverte (« Lot 2 : séquenceur de patterns », 15 fichiers dans
  l'ancien module `app/`). Elle recoupe la PR #3, qui remplace `app/` : si la #2 est fusionnée
  d'abord, la #3 aura des conflits sur `app/`.

---

## 2026-12-21 — Dépôt complet, releases et builds précédents

> oui et assure toi que l'intégralité du projet soit dedans, ainsi que les releases et les
> précédents builds ainsi que tout le changelog

- Dépôt : ajout de `docs/historique.md` (ce journal), du didacticiel en PDF et de 17 captures
  d'écran (`docs/captures/`) ; le README renvoie aux releases, à l'historique et aux captures.
- Builds précédents retrouvés ou refaits :
  - 0.3.0 : archives Linux et Windows d'origine (empreintes identiques à celles de la session 1) ;
    APK reconstruit depuis le commit `204052c` (même code, version 0.3.0 code 6, même clé de
    signature, même taille ; empreinte différente : le fichier d'origine avait été remplacé par la
    0.4.0 dans le dossier Partage) ;
  - 0.2.0 à 0.2.3 : APK de debug produits par la CI GitHub de blgms (artefacts conservés), versions
    0.2.0 à 0.2.3 (codes 2 à 5) vérifiées dans les APK ;
  - 0.1.0 : pas de build (socle du projet, sans application).
- Releases publiées sur le fork, de v0.1.0 à v0.4.0, notes tirées du CHANGELOG, binaires joints.
- Fork : `refonte-multiplateforme` devient la branche par défaut ; commentaire sur la PR #3 pour
  expliquer son lien avec la PR #2 de blgms.

Résultat (2026-12-21) :

- commit `9fb7fc3` (historique, didacticiel PDF, captures, README, CHANGELOG) poussé sur le fork ;
  la PR #3 compte 9 commits, fusionnable ;
- tags annotés poussés **sur le fork uniquement** : `v0.1.0` (`73419c4`), `v0.2.0` (`25cf484`),
  `v0.2.1` (`9eb4c01`), `v0.2.2` (`aeb1e26`), `v0.2.3` (`ff55671`), `v0.3.0` (`204052c`),
  `v0.4.0` (`9fb7fc3`) ; aucun tag ajouté chez blgms ;
- 7 releases publiées (https://github.com/totorock-91/hydrogenoid/releases), la 0.4.0 marquée
  « Latest » : 20 fichiers (APK, archives Linux et Windows, guide HTML, didacticiel PDF, démo,
  SHA256SUMS), empreintes vérifiées identiques en ligne et en local ;
- branche par défaut du fork : `refonte-multiplateforme` ;
- commentaire publié sur la PR #3 (lien avec la PR #2, conflits possibles sur `app/`, releases) et
  description de la PR complétée (releases, historique, captures).
- Vérification complète (local et GitHub) : rien en attente, `main` du fork identique à celui de blgms,
  branche sans retard sur `blgms:main`, tags et releases identiques, tests relancés au vert (21 + 13 +
  53), CI du fork verte sur les trois derniers commits. PR #3 fusionnable ; sa CI attend l'accord de
  blgms (première contribution). Si la PR #2 de blgms (versions jusqu'à 0.4.1) est fusionnée d'abord :
  8 conflits à résoudre (README et `app/`) et renumérotation de la nôtre en 0.5.0.
- Fork : description et mots-clés ajoutés (drum-machine, hydrogen, sequencer, drumkit, midi, android,
  linux, windows, kotlin-multiplatform, compose-multiplatform, audio-engine, oboe).

---

## 2026-12-21 — Feuille de route et premiers gains de performance

> pour notre projet, que peut on faire de plus pour l'améliorer et le rendre plus efficace,
> performant, et fonctionnel ? … fais les deux

Feuille de route : tickets activés sur le fork, 9 étiquettes, **20 tickets** (#1 à #20) : test sur
le vrai matériel, émulateur Android dans la CI, performance (R8, dénormaux, 16 bits, interface),
fonctions (arrière-plan Android, décompte, latence, patterns et chansons en ligne, DR-101), gros
chantiers, outillage, collaboration avec blgms ; `docs/feuille-de-route.md` les reprend avec leur lien.

Travail sur la branche `ameliorations` (pour ne pas gonfler la PR #3 avec des essais), PR interne
au fork #21 vers `refonte-multiplateforme` :

- **16 bits** (#5) : échantillons 16 bits gardés en `int16_t`, convertis à la lecture par le même
  facteur que dr_wav (1/32768) ; GMRockKit 10,5 Mo au lieu de 20,9 Mo, TR-808 0,4 au lieu de 0,8 ;
  kits 24 bits inchangés. Rendus de référence (démo GM en 44,1 kHz/16 bits et 48 kHz/24 bits, démo
  TR-808 en FLAC) **identiques à l'octet près** avant et après.
- **Dénormaux** (#4) : garde FTZ/DAZ (x86) ou FZ (ARM) pendant tout le rendu ; test dédié.
- **R8** (#3) : code 25 Mo → 2,5 Mo, APK 26,9 → 18,8 Mo ; les 44 méthodes JNI gardent leur nom.
  Le reste de l'APK : kit GMRockKit (10,8 Mo, gardé en WAV pour rester compatible avec Hydrogen)
  et moteur natif pour trois processeurs.
- **Interface** (#6) : le champ `lastMidiNote`, jamais lu, mettait à jour l'état global à chaque
  note ; supprimé, test « une note sans enregistrement ne touche pas l'état ».
- **CI** (#16, #2) : actions à jour (checkout v7, setup-java v6, upload-artifact v7,
  download-artifact v8) ; APK release signé avec une clé de test jetable, puis job
  « émulateur Android 13 » : installation, démarrage, 2 000 frappes aléatoires (réseau coupé),
  logcat et captures d'écran en artefacts.
- Tests locaux : moteur 63 vérifications, cœur 21, PC 13, tous au vert.

---

## 2026-12-21 — Suite de la feuille de route : DR-101, décompte, lecture écran éteint, latence

> reçu merci, une fois fais tu pourras continuer sur les autres points
> reprends tout ce que tu faisais avant de t'arrêter

- **Premier passage dans l'émulateur** : échec, mais faux positif. Le lanceur Google et un service
  système de l'émulateur plantaient d'eux-mêmes, et la navigation par gestes sortait le test de
  l'appli. Hydrogenoid, lui, démarrait bien (AAudio 48 kHz, tampon 1 920 trames, kits 10,5 Mo,
  aucun plantage ni blocage). Script corrigé : seuls les plantages de Hydrogenoid comptent, 4 séries
  de 500 frappes avec relance, écran de Pixel 5. Passage suivant : **vert**, 2 000 frappes, 0 plantage.
- Écran de 320 dp (vu dans l'émulateur) : TAP était coupé → barre de transport compacte sous
  380 dp. Android : les alertes mémoire distinguent la mémoire faible de la mise en arrière-plan.
- **DR-101** (#11) : action de pad « Jouer un pattern choisi ».
- **Décompte** (#8) : moteur version 5, décompte calé à l'échantillon près (un clic par temps,
  accent sur le premier), seulement quand l'enregistrement est armé ; nouvel écran **Préférences**
  (0, 1 ou 2 mesures). Test : 4 clics à 120 BPM, première note pile à 96 000 trames.
- Interruption (limite d'usage) : les fichiers temporaires de la session avaient disparu. Les
  scripts de génération des guides HTML/PDF sont maintenant **dans le dépôt** (`tools/docs/`) ;
  le PDF régénéré est identique au précédent.
- **Lecture écran éteint sur Android** (#7) : service de premier plan « lecture » avec notification
  (bouton Arrêter) et verrou de veille pendant la lecture, pour que MIUI ne coupe pas une prise ;
  touches média (casque Bluetooth) ; « garder l'écran allumé » devient un réglage. Vérifié dans
  l'émulateur : le service démarre avec la lecture et s'arrête avec elle.
- **Latence** (#9) : moteur version 6 ; Préférences › Sortie audio affiche la latence estimée et
  les décrochages ; tampon réglable (en direct sur Android, sortie rouverte sur PC) ; choix du
  périphérique de sortie sur PC. Essayé sur la vraie sortie du PC (PulseAudio) : 3 sorties listées,
  bascule et retour, repli sur la sortie du système si le nom n'existe plus, latence 16 ms.
- **Bug trouvé par le nouveau test** (antérieur) : deux réglages changés coup sur coup écrivaient
  dans le même fichier temporaire, et la seconde écriture pouvait **effacer le fichier de réglages**
  (même risque pour la sauvegarde automatique). Corrigé : temporaire unique, verrou par fichier,
  écritures des réglages en série et dans l'ordre ; test de 200 écritures simultanées (il échouait
  sur l'ancien code).
- Menus déroulants : la flèche reste visible quand un nom long est tronqué. Une première version
  vidait le menu des patterns sur téléphone : vu sur les captures et corrigé avant le commit.
- Tests locaux : moteur 72 vérifications, cœur 22, PC 15, au vert ; CI du fork au vert.
- **Patterns et chansons en ligne** (#10) : la bibliothèque partagée d'Hydrogen (index du dépôt
  « Song-and-pattern-repository » sur GitHub : 283 patterns, 26 chansons), recherche, patterns
  du kit de la chanson en tête, « Ajouter » ou « Ouvrir », empreinte SHA-256 vérifiée. Essayé
  sur le vrai dépôt : **309 fichiers sur 309** téléchargés avec la bonne empreinte et lus ; les
  26 chansons utilisent GMRockKit (fourni). 273 patterns indiquent « GMkit », l'ancien nom de
  GMRockKit : reconnu comme le même kit. Les `.h2pattern` d'Hydrogen 0.9 à 1.1 donnent
  maintenant leur kit (`<pattern_for_drumkit>`).
- **Confirmation avant de remplacer une chanson modifiée** (nouvelle chanson, ouverture) :
  « Nouvelle chanson » perdait jusque-là les modifications sans prévenir. Enregistrer / Ne pas
  enregistrer / Annuler ; rien n'est remplacé si l'enregistrement échoue.
- CI : un échec du job PC venait d'un téléchargement raté du plugin Kotlin chez Gradle (passager) ;
  le run suivant est vert, émulateur compris (service de lecture vérifié).
- **Automation de vélocité** (#14), d'après le code source d'Hydrogen 1.2.7 : courbe par colonne
  appliquée aux notes du mode chanson, à l'export WAV et MIDI. Hydrogen a un test fonctionnel
  sur ce point (une chanson et son rendu de référence) : **notre rendu passe son critère à
  l'identique** (même nombre de trames, 0 échantillon hors de ±1 sur 400 912), après avoir aligné
  la fin des exports sur la règle d'Hydrogen (tampons de 1 024 trames, 200 trames de silence).
  Ses fichiers MIDI de référence contiennent une vélocité de 129, invalide : bornée à 127 chez
  nous. Ces références sont maintenant rejouées à chaque test (`HydrogenReferenceTest`).
- En comparant aussi le test `test_adsr` d'Hydrogen : longueur identique, 0,25 première seconde
  identique, puis des écarts à partir du charleston ouvert (attaque, relâchement, couches qui se
  chevauchent). Ticket **#22** ouvert avec la méthode de reproduction.
- Tests locaux : moteur 83 vérifications, cœur 23, PC 19 (dont 2 contre les références
  d'Hydrogen), au vert.
- **Robustesse** (#18) : nouveau programme de test du moteur. Il envoie des milliers de fichiers
  WAV, FLAC et Ogg abîmés aux décodeurs, puis bombarde le moteur de commandes depuis un fil
  « interface » pendant le rendu audio, avec un troisième fil qui lit le journal. Lancé sous
  AddressSanitizer + UBSan (8 000 fichiers abîmés : aucune erreur mémoire) et ThreadSanitizer
  (48 516 commandes croisées avec le fil audio : **aucun accès concurrent**, le moteur sans
  verrou tient). Ce que ça a trouvé, et qui est corrigé :
  - le **clic du métronome** (décompte compris) était ajouté *après* le limiteur : sur un passage
    fort, la sortie montait à 1,37 et écrêtait la sortie analogique, donc la prise vers le
    DP-008EX ;
  - un débordement d'entier dans le décodeur FLAC tiers sur un fichier abîmé (sans danger en
    pratique) : les décodeurs sont compilés avec `-fwrapv` ;
  - côté Kotlin, 2 700 fichiers abîmés (.h2song, .h2pattern, drumkit.xml, MIDI, index en ligne) :
    aucun blocage, mais le lecteur MIDI lisait hors du fichier sur une longueur de bloc géante,
    maintenant refusée proprement.
  Nouveau job de CI « Moteur sous sanitizers » à chaque push.
- **#22 (en cours)** : l'écart sur `test_adsr` vient surtout de l'interpolation. Hydrogen 1.2.7
  interpole en linéaire par défaut, nous en Hermite. Les cinq modes d'Hydrogen sont maintenant
  repris à l'identique, linéaire par défaut, au choix dans les Préférences. À 48 kHz, le début
  de `test_adsr` passe de 23 305 à 98 échantillons hors ±1. Reste une bizarrerie de l'ADSR
  d'Hydrogen (l'enveloppe avance aussi sur les trames du tampon audio d'avant la note) : non
  reproduite pour l'instant.

---

## 2026-12-21 — Fusion de la PR #21, releases automatiques, réglages d'échantillon

> reprends tout ce que tu faisais avant de t'arrêter

- CI verte sur les trois derniers commits (dont le nouveau job « Moteur sous sanitizers ») :
  **PR #21 fusionnée** dans `refonte-multiplateforme` (`8406d9e`). Elle a fermé 13 tickets
  (#2 à #11, #14, #16, #18). La PR #3 vers blgms porte maintenant 21 commits, toujours fusionnable.
- **Releases automatiques** (#17, PR #23) : un tag `vX.Y.Z` vérifie la version et le CHANGELOG,
  lance les tests, construit APK, Linux, Windows, guide HTML, didacticiel PDF et empreintes, puis
  crée une release **en brouillon**. L'APK n'est signé que si la clé est dans les secrets du dépôt
  (rien n'y a été mis : la clé reste sur ton disque) ; sinon il est joint non signé. Une release
  publiée n'est jamais modifiée ; un mode « essai » construit tout sans rien publier.
  `tools/release/set-version.sh` change la version aux trois endroits où elle est écrite, et un
  test vérifie qu'ils restent égaux.
- **Idées de la PR #2 de blgms** (#19, PR #24) : presque tout existait déjà dans la refonte
  (pause et arrêt distincts, note jouée à l'ajout, signature et tempo réglables, patterns
  multiples, barre compacte). Ajouté : la prise en direct peut être gardée au tick près, sans
  calage sur la grille, comme dans Hydrogen (Préférences).
- **Réglages de l'éditeur d'échantillons d'Hydrogen joués** (#13 en partie, PR #25) : début, fin,
  boucles avant/arrière/aller-retour et enveloppes de volume et de panoramique, appliqués au
  chargement comme dans Hydrogen. Vérifié sur une chanson de test d'Hydrogen (caisse claire
  bouclée trois fois : 19 526 trames, comme Hydrogen). Le fuzzing sous UBSan a trouvé un
  débordement d'entier dans ce nouveau code sur des valeurs aberrantes : corrigé avant la fusion.
- **#22** : analyse consignée dans le ticket. L'écart restant sur `test_adsr` vient d'une
  particularité de l'ADSR d'Hydrogen, qui dépend de la taille de son tampon audio. Elle ne joue
  que sur les instruments avec une attaque ou un déclin réglés ; proposé de ne pas la reproduire.
- **Découpe d'`AppController`** (#15, première étape, PR #26) : les réglages sont lus et écrits
  par `SettingsCodec` (testé par un aller-retour de chaque réglage), et le contenu en ligne vit
  dans `OnlineContent`. Le contrôleur passe de 1 809 à 1 666 lignes, sans changement pour
  l'interface ni les tests. Les pads de la DR-101 restent dans le contrôleur : trop liés au
  routage MIDI et au moteur pour être sortis sans compliquer le code.
- **Éditeur d'échantillon** (#13, PR #27) : Kit › couche › Éditer. Repères de début, de boucle et
  de fin à faire glisser, sens et nombre de boucles, enveloppes de volume et de panoramique
  dessinées sur le résultat recalculé par le moteur, écoute, annulation. Enregistré dans la
  chanson au format d'Hydrogen. Vérifié par un test (forme d'onde avant et après réglages) et par
  des captures d'écran sur téléphone et sur PC (titre coupé et boutons tronqués corrigés avant le
  commit).

---

## 2026-12-21 — Publication de la 0.5.0

> oui publie la 0.5.0 et poste le commentaire sur la PR #3

- PR #26 (découpe d'`AppController`), #27 (éditeur d'échantillon) et #28 (docs) fusionnées après
  une CI verte ; puis PR #29 : version **0.5.0** (versionCode 10, au-dessus de la 0.4.1 de la PR #2
  de blgms), section 0.5.0 du CHANGELOG, noms de fichiers du guide. Les dates du 22 décembre
  écrites plus haut étaient fausses : corrigées en 21.
- Tag `v0.5.0` poussé sur le fork : le nouveau workflow a tout construit et testé, puis préparé
  la release en brouillon avec un APK non signé (pas de clé dans les secrets). L'APK a été
  reconstruit ici depuis le même commit et signé avec ta clé locale ; son certificat est le même
  que celui de la 0.4.0 (SHA-256 9472ed4c…), donc il s'installe par-dessus. Il a remplacé l'APK
  non signé dans la release, empreintes recalculées, puis la release a été **publiée** :
  https://github.com/totorock-91/hydrogenoid/releases/tag/v0.5.0
- `Partage/` passe à la 0.5.0 : APK signé (et en .zip), archives Linux et Windows de la release,
  guides, didacticiel, CHANGELOG, captures refaites (20, dont la bibliothèque en ligne et l'éditeur
  d'échantillon), LISEZMOI, empreintes. Les binaires 0.4.0 restent dans la release v0.4.0.
- Commentaire posté sur la PR blgms/hydrogenoid#3 : ce qu'apporte la 0.5.0, la numérotation, le lien
  vers la release, ce qui reste à essayer sur le vrai matériel. La branche a 39 commits d'avance
  sur `main` de blgms, aucun de retard.

---

## 2026-12-21 — Deux décisions

> oui et oui

- Interpolation : **linéaire par défaut**, comme Hydrogen (Hermite reste au choix dans les
  Préférences).
- Ticket #22 : la dépendance de l'ADSR d'Hydrogen à la taille de son tampon audio n'est **pas
  reproduite** ; la différence est signalée dans les limites connues du guide. Ticket fermé par la
  PR #31.

---

## 2026-12-21 — Revue complète et version 0.5.1

> fais une review totale du projet pour voir ce qui peut encore être amélioré, mets tout à jour et
> release la dernière version avec les derniers correctifs

Revue : avertissements de compilation (Kotlin, C++ en mode strict), lint Android, dépendances,
sécurité des fichiers venus d'Internet, documentation. Ce qui en est sorti :

- **Faille corrigée** : le nom d'un kit, lu dans son `drumkit.xml`, n'était nettoyé que de ses
  `/` et `\`. Un kit nommé « .. » aurait fait pointer l'installation sur le dossier parent des
  kits, puis l'aurait supprimé : chansons, réglages et journaux de l'appli. Noms maintenant
  nettoyés (`SafeNames`) et suppression refusée hors du dossier des kits ; test avec un kit piégé.
- **Archives piégées** : limites de 4 Go et 20 000 fichiers à l'extraction, téléchargement arrêté
  au-delà de la taille publiée.
- **Perte de données évitée** : ouvrir une chanson ou enregistrer une nouvelle chanson écrasait une
  chanson du même nom (une chanson en ligne « Bossa » aurait remplacé la tienne). Nom libre
  désormais (« Nom (2) »).
- **Échecs silencieux** : 22 avertissements « résultat de runCatching ignoré ». Trois cachaient de
  vrais problèmes (sauvegarde automatique, réglages, copie d'une chanson) : signalés et journalisés.
  Les autres sont volontaires, rendus explicites par `bestEffort`.
- Lint Android : touches média passées par l'API publique, icône monochrome, ressource inutilisée
  retirée ; lint ajouté à la CI. Le targetSdk reste à 36 tant que le vrai téléphone n'a pas servi.
- C++ en mode strict : aucun défaut (seulement des promotions float → double voulues).
- À jour : AGP 9.5.3, Gradle 9.9.4 (empreinte SHA-256 vérifiée, recoupée sur gradle.org),
  androidx.core 1.20.0, curseurs sur la nouvelle API de Material 3. Kotlin, Compose, coroutines,
  Oboe et miniaudio sont déjà à leur dernière version stable.
- Sauvegarde automatique écrite hors du fil de l'interface.
- Version **0.5.1** (versionCode 11).
- 0.5.1 **publiée** (tag `v0.5.1`, workflow vert, APK signé avec ta clé locale à la place de l'APK
  non signé) : https://github.com/totorock-91/hydrogenoid/releases/tag/v0.5.1 ; `Partage/` à jour
  (33 fichiers vérifiés).
- Vérification finale : la CI du commit de fusion a échoué à l'étape « touche média » de
  l'émulateur. En cause, la boîte « Pixel Launcher isn't responding » de l'émulateur, qui avait
  pris le focus (capture à l'appui). L'appli n'y était pour rien : la même étape était verte dans
  la PR. Script rendu robuste : focus rendu à Hydrogenoid (boîte système refermée) avant
  l'appui, un second essai.

---

## 2026-12-24 — Relecture de tout le code et version 0.5.2

> fais une review complète de chaque projet […], vérifie leur bon fonctionnement, et que tout est à
> jour sur github côté releases et changelogs, et build les releases des dernières versions selon
> les OS concernés par les projets et update tout localement et sur github

Lecture de tout le code (cœur, moteur C++, interface, PC, Android), puis un test par défaut
vérifiable sur PC, joué d'abord sur la 0.5.1 pour prouver qu'il y échoue. Détail dans le CHANGELOG ; les
choix à retenir :

- **Session** : la chanson ouverte, le fait qu'elle soit modifiée et la sauvegarde automatique étaient
  écrits à des moments différents, par des fils différents. Tout passe maintenant par une seule file
  d'écritures, dans un ordre tel qu'un arrêt à n'importe quel instant laisse un état cohérent :
  nouvelle chanson → son fichier d'abord ; modifications → le contenu avant l'indication qu'il faut
  le reprendre. À la fermeture, l'écriture est faite avant de rendre la main, puis plus rien n'écrit.
- **Fermeture** : le moteur était détruit même si un export ou un chargement s'en servait encore
  (plantage). Chaque appel natif passe par un verrou de lecture ; la destruction annule le travail en
  cours, attend le dernier appel, et les suivants n'ont plus d'effet.
- **Windows ne s'ouvrait pas**, depuis la 0.3.0 : androidx et JetBrains publient chacun un
  `runtime-desktop-1.13.0.jar`, et l'assemblage, qui écartait les doublons, gardait celui de 5 Ko.
  `androidx.compose.runtime.Composer` manquait, donc toute l'interface. Les essais d'avant, sous Wine,
  n'utilisaient que la ligne de commande. Chaque bibliothèque a maintenant un nom unique et un doublon
  arrête la construction. Vérifié sous Wine : fenêtre ouverte, note posée, enregistrée, refermée ; et à
  chaque envoi, par la CI, sur un vrai Windows.
- **Programme resté en mémoire (Linux)** : trouvé en ouvrant et fermant la vraie fenêtre sur un écran
  virtuel, une dizaine de fois sur une soixantaine avec la 0.5.1. La fenêtre détruite, une erreur X
  arrivait pendant l'arrêt de Java : le fil qui la traitait était gelé avec le verrou de l'écran, et
  la bibliothèque OpenGL l'attendait pour finir. Le programme s'arrête maintenant sans détruire la
  fenêtre d'abord : aucun blocage sur 170 fermetures.
- **Chargement des kits** : un seul à la fois, toujours avec les instruments du moment.
- **Chansons longues** : Compose ne représente pas les très grandes tailles dans ses contraintes et
  lève une exception. La grille et la règle annoncent leur taille autrement et ne dessinent que ce
  qui est à l'écran (`LargeCanvas`).
- **Éditeur d'échantillon** : début et boucle superposés au départ. Repris le principe d'Hydrogen :
  la moitié basse du dessin est à la boucle, la moitié haute au début et à la fin.
- **Pistes séparées sur Android** : retirées de l'interface (elles allaient dans un dossier privé de
  l'appli) plutôt que d'ajouter le choix d'un dossier ; à reprendre si le besoin se présente.
- Vu et laissé : l'automation de vélocité non modifiable (déjà dans les limites connues), les pads
  « jouer un pattern » désignés par leur rang, une entrée MIDI Android qui échoue à s'ouvrir et reste
  affichée connectée (l'échec est au journal).
- Tests : 94 (54 avant), moteur 1 423 vérifications en normal et sous AddressSanitizer et
  ThreadSanitizer. Écrans comparés avant et après : seuls changent l'éditeur d'échantillon et, d'un
  point, les numéros de la règle.
- Version **0.5.2** (versionCode 12), publiée pour Linux et Windows, puis pour Android.
- **Nouvelle clé de signature Android** : la première était rangée dans l'ancien dossier du projet et a
  disparu avec lui, sans copie. Android refuse donc la mise à jour depuis la 0.5.1 ; la marche à suivre
  est au § 1 du guide. L'APK publié est celui que la CI a construit à l'étiquette `v0.5.2`, signé à la
  main. Certificat : SHA-256 `d42d95f8…e0a639c8`. La clé n'est pas dans le dépôt, mais dans ses secrets
  GitHub : les prochaines versions seront signées par la CI (essayé à blanc, même certificat).

---

## 2026-12-24 — Les changements de blgms intégrés

> c'est tout bon ? tout est à jour ?

La PR blgms/hydrogenoid#3 était en conflit : blgms a continué son module `app/` jusqu'à la 0.5.5, puis
l'a fusionné dans son `main`. Avec ton accord, ces changements sont intégrés à la refonte.

- **Fusion** : 11 conflits, dans le `README.md` et dix fichiers d'`app/`, que la refonte avait
  remplacé. Sa structure est gardée.
- **Comparaison** du code et des notes de version de blgms avec la refonte. Elle faisait déjà presque
  tout, souvent par un autre chemin : bascule de pattern en fin de boucle, notes gardées par position
  au changement de kit (sans arrêter la lecture), rotation sans coupure, arrêt qui désarme
  l'enregistrement, métronome accentué, patterns à la demande, session reprise au lancement.
- **Repris**, car absents de la refonte : le zoom en pinçant, la sortie mono et le plein écran en paysage.
- **Laissé** : le métronome par appui long sur le tempo (il a son bouton), le panneau vertical de
  vélocité (la règle et la fenêtre de la note le font), et le bouton SAT, encore sans effet chez blgms.
- **Mono** est un réglage de la chanson, comme le limiteur, muet et solo : l'export donne ce qu'on
  entend. Chez blgms, il n'agit que sur la sortie en direct et n'est pas gardé.
- **Vérifié** : chaque test ajouté échoue sans l'ajout qu'il couvre ; les exports de quatre chansons, en
  deux formats, sont identiques à l'octet près avant et après, avec le même compilateur ; seuls les
  écrans du mixeur changent ; bouton Mono essayé dans la vraie fenêtre sous Linux. Le plein écran et
  la rotation pendant la lecture sont essayés dans l'émulateur de la CI, pas encore sur un vrai
  téléphone.
- **Trouvé en regardant les captures de l'émulateur** : la barre de navigation était abîmée sur
  téléphone, déjà dans la 0.5.2. `Scaffold` ajoutait la marge des barres et de l'encoche, puis
  `NavigationBar` et `NavigationRail` l'ajoutaient encore. Corrigé (`consumeWindowInsets`) dans un
  commit à part. `PhoneInsetsTest` simule ces bords sur PC et compare avec un écran plus petit.
- Pas de nouvelle version publiée : la prochaine devra porter un numéro au-dessus de ceux de blgms
  (voir la feuille de route).

---

## 2026-12-24 — Version 0.8.0

> oui, publie la 0.8.0

- Version **0.8.0** (versionCode 22), pour Android, Linux et Windows : tout ce qui précède, depuis la
  0.5.2.
- Le numéro saute pour rester au-dessus de ceux de blgms : 0.5.5 (versionCode 18) dans son `main`, 0.7.0
  (versionCode 21) dans sa PR blgms/hydrogenoid#4. Il ne redescendra donc pas si la PR #3 est fusionnée.
- L'APK est signé par la CI avec la clé de la 0.5.2 : il s'installe par-dessus, sans rien perdre. Depuis
  la 0.5.1 ou une version plus ancienne, la marche à suivre reste celle du § 1 du guide.

---

## 2026-12-24 — Les patterns de l'appli de blgms repris

> oui, ajoute la reprise des patterns de blgms

Si la PR blgms/hydrogenoid#3 est fusionnée, la refonte s'installera par-dessus l'appli de blgms, mais elle
ne relisait pas ses patterns.

- **Reprise** (`PreviousAppPatterns`) : au tout premier lancement, son fichier `patterns.txt` devient la
  chanson « Mes patterns », rangée avec les autres, sur le pattern affiché en dernier. Les notes suivent
  la position de l'instrument dans le kit, comme chez blgms. Le fichier n'est jamais modifié.
- **Kits** : son import déballe une archive avec son propre dossier (`drumkits/Kit/Kit`), que la
  refonte ne voyait pas. La liste des kits cherche maintenant deux niveaux plus bas, comme son appli.
- **Trouvé en chemin** : aucun message de l'appli ne s'affichait, depuis la 0.3.0. Retirer le message de
  l'état relançait l'effet qui l'affichait, donc l'annulait. Corrigé dans un commit à part ; les
  messages passent au-dessus de la barre de navigation.
- **Vérifié** : les deux versions du code de blgms (0.5.5 et PR #4) ont écrit 19 482 fichiers au hasard,
  dont 4 965 abîmés ensuite ; la reprise donne exactement ce que son appli relit (5,6 millions de notes).
  Dans l'émulateur, ses deux applis, compilées depuis ses sources et signées avec la même clé que
  celle-ci, ont été utilisées au doigt puis mises à jour : patterns, noms, tempo et kit sont là. Chaque
  test ajouté échoue sans ce qu'il couvre.
- **Test fragile corrigé** : celui des patterns en ligne laissait 1,2 s au téléchargement et a échoué une
  fois, l'ordinateur étant très chargé. Il attend maintenant la fin du téléchargement.
- **Limite** : Android n'installe par-dessus que si la signature est la même. Les APK de la CI de blgms
  ont chacun une clé différente (trois vérifiés) : il faut les désinstaller, ce qui efface tout avant
  que la refonte puisse lire. La reprise sert donc à qui compile sur le même ordinateur, ou le jour où
  les APK auront une clé fixe.
- **Laissé** : l'enchaînement de sa chanson (`song.txt`, PR #4 seulement), dont le format peut encore
  changer.

---

## 2026-12-24 — Version 0.8.1

> une fois update et release […]

- Version **0.8.1** (versionCode 23), pour Android, Linux et Windows : la reprise des patterns de blgms, les
  messages de nouveau visibles et les kits rangés dans un sous-dossier.
- L'APK est signé par la CI avec la même clé que la 0.8.0 : il s'installe par-dessus, sans rien perdre.

---

## 2026-12-24 — Relecture de tout le code

> relis aussi tout le code […]

Tout le code a été relu, sauf les bibliothèques d'autres auteurs. Sept défauts trouvés, reproduits avant
d'être annoncés, puis corrigés avec ton accord ; deux de plus vus en corrigeant le premier.

- **Modification pendant la lecture** : le moteur met les notes en file d'attente un peu en avance, et
  swing, avance, retard et humanisation les écartent de leur place. Renvoyer la chanson vidait la file :
  une note en retard, pas encore jouée, se perdait ; une note en avance, déjà jouée, revenait. Pour une
  modification toutes les demi-secondes, 60 frappes sur 65 avec un retard de 0,8, 69 avec une avance. La
  file garde maintenant les premières et se souvient des secondes (`Engine::restartQueue`) : au test, une
  modification à chaque bloc audio donne les mêmes frappes, à une trame près. La même remise à zéro
  coupait les clics d'un décompte.
- **Vu en le corrigeant** : en boucle, la position compte les tours déjà joués ; une longueur différente
  la plaçait donc ailleurs dans la chanson. Elle repart du tour en cours.
- **Patterns virtuels** : seule la conversion pour le moteur les dépliait, en mode chanson. C'est
  maintenant `Song.playedPatterns`, dont se servent aussi le mode pattern, l'export MIDI et la longueur
  des colonnes.
- **Kit plus petit** : l'écran et le guide promettaient que les notes étaient gardées. Hydrogen demande
  s'il faut garder les instruments en trop ; ici, ils restent d'office, avec leurs sons, jusqu'au dernier
  qui a des notes : chacun garde son rang, et un kit plus grand rend à chaque note son instrument. ↶
  revient à l'ancien kit.
- **Lien symbolique** : `File.deleteRecursively` le suit. `deleteTree` essaie d'abord de supprimer le lien
  lui-même, et ne passe jamais au travers.
- **Vérifié** : chaque test ajouté échoue sans sa correction ; moteur sous AddressSanitizer et
  ThreadSanitizer, sans alerte (18 avant pour un export pendant la lecture) ; les 80 exports WAV et les
  20 exports MIDI des chansons du dépôt sont identiques à l'octet près avant et après.
- **Vu et laissé** : sur PC, si la sortie audio choisie est débranchée pendant la lecture, le son ne repart
  sans doute pas tout seul (vu dans le code, pas essayé).
- Pas de nouvelle version.

### Le Java du paquet Windows, fixé et vérifié

> oui […]

Le service d'Adoptium qui donnait « le dernier Temurin 21 » a été coupé ce jour-là, pendant un incident de
sécurité chez eux : la CI ne pouvait plus assembler le paquet Windows.

- **Changement** (`downloadWindowsJre`) : une version précise, 21.0.13.1+2, prise dans les publications
  GitHub d'Adoptium et refusée si son empreinte SHA-256 n'est pas celle écrite dans la construction. Un
  fichier remplacé chez eux arrêterait donc la construction. Essayé dans les deux sens.
- **Versions déjà publiées** : la 0.8.0 et la 0.8.1 ont été construites à 07:44 et 09:14 (UTC), avant la
  première activité malveillante relevée (12:49). Leur Java pour Windows est identique, fichier par
  fichier, à celui qu'Adoptium a publié le 20 novembre ; son empreinte est aussi celle que le dépôt de
  Scoop a enregistrée ce jour-là. Rien à refaire.
- **En échange** : cette version ne suit plus les mises à jour toute seule. La regarder fait partie des
  étapes d'une publication (didacticiel, partie 7).

---

## 2026-12-24 — Version 0.8.2

> oui […]

- Version **0.8.2** (versionCode 24), pour Android, Linux et Windows : les corrections de la relecture et le
  Java du paquet Windows, fixé et vérifié (21.0.13.1+2, toujours le plus récent des Temurin 21).
- L'APK est signé par la CI avec la même clé que la 0.8.1 : il s'installe par-dessus, sans rien perdre.

---

## 2026-12-24 — Sortie audio débranchée sur PC : vérifié, puis corrigé

> oui […]

Le doute noté plus haut était fondé, et le défaut plus grave que prévu. Essayé sur des serveurs de son
privés (PipeWire, PulseAudio) avec deux sorties virtuelles, dont une « USB » retirée pendant la lecture.

- **Sortie choisie, Linux** : le serveur de son tue le flux et miniaudio ne le voit pas. Silence définitif,
  position arrêtée, sortie toujours annoncée ouverte ; ensuite, fermer l'appli ou changer de sortie la
  figeait : `ma_device_uninit` attend un fil audio que plus rien ne réveille.
- **Sortie choisie, Windows** (essayé sous Wine) : silence définitif aussi, sans blocage.
- **Sortie du système** : PipeWire et PulseAudio déplacent le flux eux-mêmes ; sous Windows, miniaudio s'en charge
  (lu dans son code).
- **Correction** (`audio_device_miniaudio.cpp`) : le fil audio est réveillé avant la fermeture ; un petit fil
  regarde deux fois par seconde si la sortie joue encore, la rouvre sur celle du système, puis revient sur la
  sortie choisie quand elle réapparaît. Les Préférences affichent la sortie qui joue vraiment.
- **Vérifié** : `h2engine_device` (12 vérifications, dont l'arrêt juste après un débranchement et le serveur de
  son redémarré) échoue sur la 0.8.2 et passe maintenant, AddressSanitizer compris ; il tourne dans la CI.
- **Pas vérifié** : une vraie carte USB, un vrai Windows, et sous Wine le retour sur la sortie rebranchée (sa
  liste des sorties est figée au démarrage).

---

## 2026-12-24 — Paquet Linux : de nouveau utilisable ailleurs que sur les toutes dernières distributions

Vu en ouvrant la vraie fenêtre de la 0.8.2 dans un conteneur Ubuntu 24.04, pour l'essai de la sortie audio :
« Le moteur audio n'a pas pu être chargé ».

- **Cause** : la machine de GitHub `ubuntu-latest` est passée de la 24.04 à la 26.04 à l'automne 2026. Compilé
  là, `libh2engine.so` exige la glibc 2.43 (`sqrtf`, `log10f`). Toutes les versions de la 0.5.0 à la 0.8.2 sont
  touchées ; la 0.3.0 et la 0.4.0, compilées sur une 24.04, ne le sont pas.
- **Correction** : le PC est construit sur `ubuntu-24.04`, nommée, dans `build.yml` et `release.yml`, et une étape
  refuse un paquet qui exige plus que la glibc 2.38.
- **Vérifié** : la bibliothèque publiée ne se charge ni sur Ubuntu 24.04, ni sur Debian 13, ni sur Fedora 43 ; le
  nouveau paquet y passe son autotest (`--selftest`). Ubuntu 22.04 et Debian 12 restent trop anciennes, comme avant.

---

## 2026-12-24 — Version 0.8.3

> oui […]

- Version **0.8.3** (versionCode 25), pour Android, Linux et Windows : la sortie audio débranchée et le paquet
  Linux utilisable dès la glibc 2.38. Java du paquet Windows : 21.0.13.1+2, toujours le plus récent des
  Temurin 21.
- L'APK est signé par la CI avec la même clé que la 0.8.2.

---

## 2026-12-26 — Revue technique complète, version 0.8.4

> Fais une revue technique complète de ce projet et corrige ce qui ne fonctionne pas. […]

Tout a été construit et lancé depuis un clone neuf : tests, sanitizers, lint, paquets, vraie fenêtre avec le
son capté sur une sortie virtuelle, kit en ligne, autotest sur Debian 13. Dépendances à jour, aucune faille
connue (base OSV), aucun secret dans l'historique.

- **Sons abîmés** : la mémoire était réservée d'après l'en-tête du fichier. Un FLAC ou un AIFF de quelques Kio
  demandait 4 Gio (`std::bad_alloc` à travers JNI, ou appli fermée par le système). Ils sont lus par morceaux.
- **OGG** : l'essai des fichiers abîmés partait d'un en-tête vide, toujours refusé ; il ne testait donc rien.
  Avec un vrai son, il a montré deux défauts : une fréquence négative, qui faisait lire le fil audio hors du
  son, et des tables de 2 Gio (près de 4 s de blocage). Le décodeur travaille maintenant dans un bloc de
  32 Mio ; les vrais fichiers essayés, jusqu'à 8 voies à 192 kHz, en demandent moins de 1.
- **Import MIDI** : une colonne vide dure une mesure à 4/4 ; hors 4/4, une mesure sans note reçoit un pattern
  vide à la bonne longueur. Reste connu : une seule signature par fichier, celle du début, et des changements
  de tempo placés au début de leur mesure.
- **PC** : commit dans la version, fenêtre bornée à l'écran, installateur.
- **Pas vérifié** : un vrai téléphone, la DR-101, une vraie carte son, l'installation sur un vrai Windows autre
  que celui de la CI.
- Version **0.8.4** (versionCode 26). Java du paquet Windows : 21.0.13.1+2, toujours le plus récent des
  Temurin 21.

## 2027-01-01 — Dernières parties jamais relues, version 0.8.5

> fais une review technique complète […]

La revue du 26 décembre n'avait pas relu en détail les effets (`fx.h`), le routage MIDI (`MidiControl.kt`) et
l'interface (`ui/`). C'est fait, en entier. Le routage MIDI n'a rien montré ; le reste, quatre défauts.

- **Pré-délai de la réverbération** : sa ligne à retard n'était alimentée que si le pré-délai dépassait 0. Ramené
  à 0, elle gardait le son de ce moment-là, rejoué dès que le curseur remontait : niveau 0,54 mesuré après
  20 s de silence. Elle est maintenant toujours alimentée ; sans pré-délai, le son ne change pas.
- **WAV flottant abîmé** : les valeurs qui ne sont pas des nombres passaient du fichier au mixage. Une seule, avec
  la réverbération, rendait invalides 45 741 valeurs sur 48 000 dans la première seconde. Au-delà de 10 000
  (le plein niveau vaut 1), une valeur est lue comme du silence, comme les infinis.
- **Enveloppe de l'éditeur d'échantillons** : `rememberUpdatedState` n'est à jour qu'à l'image suivante, et une
  souris envoie plusieurs mouvements par image. Un geste qui change l'ordre des points doit garder sa propre
  liste. Les repères de la forme d'onde n'ont pas ce défaut : ils sont désignés par leur nom, pas par leur rang.
- **Singulier** : « 1 mesures » s'affichait à chaque nouvelle chanson.
- **Pas vérifié** : un vrai téléphone, la DR-101, une vraie carte son, et ce que chaque sortie audio fait
  entendre de valeurs invalides.
- Version **0.8.5** (versionCode 27). Java du paquet Windows : 21.0.13.1+2, toujours le plus récent des
  Temurin 21.
