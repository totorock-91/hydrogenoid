# Changelog

Tous les changements notables du logiciel sont consignés ici.
Format inspiré de [Keep a Changelog](https://keepachangelog.com/fr/1.1.0/), numérotation
[SemVer](https://semver.org/lang/fr/). Le journal des échanges et des décisions est dans
[HISTORIQUE.md](HISTORIQUE.md).

## [Non publié]

## [0.5.1] - 2026-12-21

Correctifs issus d'une revue complète du projet : sécurité des kits téléchargés, chansons qui ne
s'écrasent plus, sauvegardes qui signalent leurs échecs, outils à jour.

### Corrigé

- **Sécurité des kits téléchargés** : un kit dont le nom (dans son `drumkit.xml`) valait « .. »
  ou « . » pouvait, à l'installation, faire supprimer les données de l'appli (chansons,
  réglages, kits). Les noms tirés de données extérieures sont maintenant nettoyés (points en tête,
  noms réservés de Windows, longueur bornée) et l'installation ne supprime jamais rien hors du
  dossier des kits.
- **Archives piégées** : extraction limitée à 4 Go et 20 000 fichiers ; le téléchargement d'un kit
  s'arrête dès qu'il dépasse la taille publiée.
- **Chansons écrasées** : ouvrir une chanson (fichier ou chanson en ligne), ou enregistrer pour la
  première fois une chanson, écrasait une chanson du même nom déjà présente. Elle prend maintenant
  un nom libre (« Nom (2) ») ; un fichier identique est simplement réutilisé.
- **Erreurs d'écriture silencieuses** : un échec de la sauvegarde automatique est signalé à
  l'écran (une fois) et au journal ; les échecs d'enregistrement des réglages et de copie d'une
  chanson sont journalisés, et une copie impossible laisse la chanson marquée à enregistrer.
- Android : touches média gérées par l'API publique (`onKeyDown`) au lieu d'une méthode réservée
  d'androidx ; icône monochrome pour les icônes thématiques d'Android 13 et plus.

### Modifié

- Sauvegarde automatique écrite hors du fil de l'interface (pas d'à-coup pendant l'édition).
- Outils : AGP 9.5.3, Gradle 9.9.4 (archive vérifiée par son empreinte SHA-256), androidx.core
  1.20.0 ; curseurs sur la nouvelle API de Material 3 ; plus aucun avertissement de compilation ;
  lint Android dans la CI ; erreurs volontairement ignorées rendues explicites (`bestEffort`, qui
  ne masque plus l'annulation d'une coroutine).
- Tests : noms dangereux, kit piégé nommé « .. », archives trop grosses, chansons homonymes,
  glissé d'un curseur.

## [0.5.0] - 2026-12-21

Des prises plus sûres vers l'enregistreur (décompte calé, lecture écran éteint, métronome qui
n'écrête plus), plus de fidélité à Hydrogen (automation de vélocité, interpolation, éditeur
d'échantillon, fin des exports : son test fonctionnel passe à l'identique), la bibliothèque de
patterns et de chansons d'Hydrogen, et un moteur vérifié sous sanitizers et par fuzzing.

### Modifié

- **Deux fois moins de mémoire pour les kits** : les échantillons 16 bits (WAV, AIFF, FLAC)
  restent en 16 bits en mémoire et sont convertis pendant la lecture (GMRockKit : 10,5 Mo au lieu
  de 20,9 Mo). Le son est identique à l'octet près (vérifié sur les démos d'Hydrogen).
- **APK plus léger** : code optimisé et réduit par R8 (code : 25 Mo → 2,5 Mo ; APK : 26,9 Mo →
  18,8 Mo), démarrage plus rapide. Le reste de l'APK est le kit GMRockKit et le moteur natif.
- **Plus de pics de CPU dans les fins de réverb** : les nombres « dénormaux » sont remis à zéro
  pendant le rendu (x86 et ARM), en temps réel comme à l'export.
- **Interface plus fluide en jouant de la DR-101** : une note reçue ne redessine plus toute
  l'interface.
- Écrans étroits (moins de 380 dp) : barre de tempo compacte et boucle en icône, rien n'est coupé.
- Journal (Android) : les alertes mémoire distinguent la mémoire faible pendant l'utilisation de
  la simple mise en arrière-plan.
- Moteur natif : version 10 (décompte, latence, sortie audio, automation de vélocité, interpolation,
  réglages et forme d'onde des échantillons).
- **Éditeur d'échantillon** (Kit › couche › Éditer) : repères de début, de boucle et de fin sur la
  forme d'onde, sens et nombre de boucles, enveloppes de volume et de panoramique dessinées sur
  le résultat (recalculé par le moteur), écoute ; annulable, enregistré dans la chanson au format
  d'Hydrogen.
- **Réglages de l'éditeur d'échantillons d'Hydrogen joués** : début, fin, boucles (avant,
  arrière, aller-retour) et enveloppes de volume et de panoramique des couches éditées dans
  Hydrogen sont appliqués au chargement, comme Hydrogen 1.2 ; essayé sur la chanson de test
  d'Hydrogen 1.2.2 (caisse claire bouclée 3 fois : 19 526 trames, comme Hydrogen). Rubber Band
  n'est pas pris en charge (signalé dans le journal).
- Code : `AppController` allégé : réglages lus et écrits par `SettingsCodec` (testé par un
  aller-retour), contenu en ligne dans `OnlineContent`.
- **Releases automatiques** : un tag `vX.Y.Z` construit et teste tout (APK, Linux, Windows,
  guide, didacticiel, empreintes) et prépare une release en brouillon ; APK signé seulement si la
  clé est dans les secrets du dépôt. `tools/release/set-version.sh` change la version partout ;
  un test vérifie qu'APK, cœur et PC annoncent la même version.
- **Interpolation comme Hydrogen** : les notes transposées et les échantillons rééchantillonnés
  (44,1 kHz joués à 48 kHz, courant sur téléphone) utilisent par défaut l'interpolation linéaire
  d'Hydrogen (avant : Hermite). Les cinq modes d'Hydrogen sont au choix dans les Préférences,
  formules identiques. Sur le test `test_adsr` d'Hydrogen à 48 kHz, le début passe de 23 305 à
  98 échantillons hors ±1.
- **Robustesse** : nouveau programme de test du moteur (`h2engine_robustness`) qui envoie des
  milliers de fichiers WAV, FLAC et Ogg abîmés aux décodeurs, puis bombarde le moteur de commandes
  depuis un autre fil pendant le rendu audio. En CI : sous AddressSanitizer + UBSan (3 000
  fichiers par décodeur) et ThreadSanitizer, sans aucune erreur ni accès concurrent. Côté Kotlin,
  2 700 fichiers abîmés (.h2song, .h2pattern, drumkit.xml, MIDI, index en ligne) sont lus ou
  refusés proprement, sans blocage. Les décodeurs tiers sont compilés avec `-fwrapv` (débordement
  d'entier sur un FLAC abîmé, trouvé par UBSan).
- **Fin des exports comme dans Hydrogen** : sans réverb, le fichier s'arrête au même endroit que
  l'export d'Hydrogen (plus rien ne sonne, ou 200 trames de silence complet), la traîne réglée
  servant de maximum ; avec une réverb, celle-ci s'éteint entièrement comme avant.
- Ligne de commande : `--render` utilise le mode chanson comme l'export d'Hydrogen (`--mode
  pattern` pour le pattern sélectionné).
- Export MIDI : vélocité tronquée comme dans Hydrogen (127 × vélocité), au lieu d'arrondie.
- Chanson manquant d'échantillons : si son kit est dans les kits en ligne, le message l'indique.
- CI : actions GitHub à jour ; l'APK release (R8) est installé et lancé dans un **émulateur
  Android 13** à écran de Redmi (393 dp) à chaque push : démarrage, 2 000 frappes aléatoires en
  quatre séries, journal et captures d'écran en artefacts. Premier lancement réel de l'appli sous
  Android : démarrage, moteur, sortie AAudio et kits fonctionnent.

### Ajouté

- **Prise sans quantification** (Préférences, « Caler la prise sur la grille ») : décoché, les
  frappes enregistrées en direct gardent leur place au tick près, comme dans Hydrogen sans
  quantification ; idée reprise de la PR blgms/hydrogenoid#2 (#19).
- **Décompte avant une prise** : quand l'enregistrement ● est armé, la lecture démarre après
  1 mesure de clics (aucun, 1 ou 2 au choix dans ☰ › Préférences), calée à l'échantillon près sur
  la mesure qui va jouer (signature comprise) ; « Décompte 4, 3, 2, 1 » dans l'affichage de
  position. Sans enregistrement, pas de décompte.
- Écran **Préférences** (réglages de l'appli, hors chanson).
- **Android : lecture écran éteint et en arrière-plan** : service de premier plan avec la
  notification « Hydrogenoid — lecture » (bouton Arrêter) et verrou de veille partiel pendant la
  lecture, pour que MIUI ne coupe pas une prise ; « Garder l'écran allumé pendant la lecture »
  devient un réglage (Préférences). Touches média (casque Bluetooth, clavier) : lecture/pause, arrêt.
- **DR-101 : jouer un pattern précis depuis un pad** (action « Jouer un pattern choisi ») : le
  pattern démarre à la fin de celui en cours, la lecture se lance si elle était arrêtée, comme
  l'action « select and play pattern » d'Hydrogen ; idéal pour arranger un morceau en direct.
- **Automation de vélocité du mode chanson** jouée, exportée en WAV et en MIDI, comme dans
  Hydrogen 1.2 (courbe par colonne, interpolation linéaire, vélocité bornée). Le test fonctionnel
  d'Hydrogen passe à l'identique : même nombre de trames et chaque échantillon à ±1 de son rendu
  de référence (critère d'Hydrogen) ; vélocités MIDI identiques (Hydrogen écrit 129, octet
  invalide : borné à 127).
- **Patterns et chansons en ligne** (☰) : la bibliothèque partagée des utilisateurs d'Hydrogen
  (283 patterns, 26 chansons, index du projet Hydrogen sur GitHub). Recherche, patterns du kit
  de la chanson en tête, « Ajouter » (pattern) ou « Ouvrir » (chanson) ; taille et empreinte
  SHA-256 vérifiées, liste gardée en cache. Vérifié sur le vrai dépôt : les 309 fichiers se
  téléchargent avec la bonne empreinte et sont lus sans erreur.
- **Confirmation avant de remplacer une chanson modifiée** (nouvelle chanson, ouverture) :
  Enregistrer / Ne pas enregistrer / Annuler ; rien n'est remplacé si l'enregistrement échoue.
- **Latence et sortie audio** (Préférences) : latence de sortie estimée, décrochages depuis le
  lancement, choix du tampon (Android : multiples de la rafale matérielle, appliqué en direct ;
  PC : la sortie est rouverte) et, sur PC, du périphérique de sortie (carte son USB, HDMI… ; repli
  sur la sortie du système si elle a disparu). Réglages conservés d'un lancement à l'autre.
- Feuille de route (`docs/feuille-de-route.md`) et tickets sur le dépôt
  [totorock-91/hydrogenoid](https://github.com/totorock-91/hydrogenoid/issues).

### Corrigé

- **Métronome et limiteur** : le clic (décompte compris) était ajouté après le limiteur du
  maître ; sur un passage fort, la sortie montait à 1,37 et écrêtait la sortie analogique, donc
  la prise sur l'enregistreur. Le clic passe maintenant avant le limiteur.
- Lecteur MIDI : un fichier abîmé avec une longueur de bloc géante faisait lire hors du fichier
  (erreur « index hors limites ») ; il est maintenant refusé proprement.

- **Réglages perdus** : deux réglages changés coup sur coup lançaient deux écritures dans le même
  fichier temporaire, et la seconde pouvait effacer le fichier de réglages (même risque pour la
  sauvegarde automatique). Les écritures d'un fichier passent maintenant une par une, dans
  l'ordre, par un temporaire unique ; test de 200 écritures simultanées.
- Patterns au format d'Hydrogen 0.9 à 1.1 (`<pattern_for_drumkit>`, celui de la plupart des
  patterns partagés) : le nom du kit prévu est maintenant lu.
- Enregistrer puis charger une autre chanson pendant l'écriture ne rattache plus la nouvelle
  chanson au fichier de l'ancienne.
- Kits en ligne hors connexion : message « pas de connexion Internet, ou serveur introuvable »
  sans le texte technique en anglais.

## [0.4.0] - 2026-12-20

La DR-101 devient le contrôleur de l'appli, l'export suit le TASCAM DP-008EX, les kits du site
d'Hydrogen s'installent en un geste et chaque session est journalisée.

### Ajouté

- **DR-101 (ou tout contrôleur MIDI) branchée = connectée** : connexion automatique au
  branchement USB (Android et PC), signalement du débranchement, reconnexion au rebranchement ;
  la connexion automatique se désactive dans « MIDI et DR-101 ».
- **Pads appris** (☰ › Pads de la DR-101) : on frappe les 16 pads dans l'ordre et chacun joue
  ensuite le pad de l'écran de même numéro, quelle que soit sa note (« MIDI Out Map » Type-1 à 6
  ou « User Map ») ; apprentissage guidé (passer, précédent, annuler), son de chaque pad entendu.
  Les pages 1–16 / 17–18 de l'écran Pads valent aussi pour la DR-101.
- **Actions de pad** : Lecture / pause, Arrêt, Enregistrement (lance aussi la lecture), Tap tempo,
  Métronome, Pattern suivant / précédent — pour piloter l'appli depuis la DR-101.
- **Moniteur MIDI** : derniers messages reçus avec leur destination, notes et canaux vus,
  détection et tempo de l'horloge MIDI, Start/Stop (pour vérifier ce qu'envoie la DR-101).
- Les frappes reçues font clignoter le pad à l'écran ; témoin MIDI dans la barre de transport (PC).
- **Kits en ligne** (Kit › Kits en ligne, ou menu ☰) : liste publiée sur hydrogen-music.org
  (index JSON d'Hydrogen 2.0, repli sur l'ancien flux XML), recherche, taille, licence ;
  téléchargement avec progression et annulation, contrôle de la taille et de l'empreinte SHA-256,
  installation puis chargement ; liste gardée hors connexion. Ligne de commande :
  `--kits-en-ligne`, `--installer-kit <nom>`.
- **Journal de session** : un fichier par lancement (15 gardés) avec appareil, sortie audio,
  réglages, MIDI, fichiers, exports, téléchargements, erreurs et plantages (pile d'appels) ;
  messages du moteur natif (ouverture de la sortie audio, échantillons illisibles, export) et
  compteurs du fil audio (décrochages, voix coupées, files pleines) ; écran « Journal de session »
  avec filtre, journal détaillé (chaque note MIDI) et export en un fichier texte ; copie dans
  logcat (Android) ou la console (PC, `HYDROGENOID_LOG=console`). Signale au lancement une session
  précédente terminée brutalement.
- Une erreur imprévue dans une tâche de fond est consignée et affichée au lieu de fermer l'appli.
- Didacticiel pour les développeurs (`docs/didacticiel-developpeur.md`, aussi en PDF), historique du
  projet (`docs/historique.md`), captures d'écran (`docs/captures/`) ; releases GitHub de chaque
  version avec ses binaires.

### Modifié

- **Export WAV** : 44,1 kHz (par défaut) ou 48 kHz, 16 bits — le format d'import du DP-008EX ;
  nom de fichier proposé en 8 caractères (`DEMOHYDR.wav`) ; pistes séparées nommées `01KICK.WAV`…
  avec un index `PISTES.TXT`. Les réglages d'export de la 0.3 sont remplacés par ces valeurs.
  Ligne de commande : 44,1 kHz / 16 bits par défaut.
- Les notes MIDI entrantes sont routées par l'application (pads appris, sinon note de
  l'instrument comme Hydrogen) ; le moteur reçoit toujours l'horloge et le transport.
- Menu : « MIDI et DR-101… », « Pads de la DR-101… », « Kits en ligne… », « Journal de session… ».
- Android : permission Internet (kits en ligne uniquement) ; HTTP non chiffré autorisé seulement
  vers hydrogen-music.org et hydro.smoors.de, qui n'ont pas de certificat HTTPS valide.
- Moteur natif : version 4 (journal, compteurs, chaînes UTF-8 sûres vers Java).

### Corrigé

- Android : reconnexion de la DR-101 après débranchement (l'identifiant du périphérique change à
  chaque branchement ; l'appli retrouve maintenant l'appareil par son nom).
- PC : identifiants d'entrées MIDI stables (ils dépendaient de l'ordre des appareils).
- Les adresses de kits contenant des espaces ou des accents sont encodées correctement.
- Compilation du moteur sur PC : sans JDK (`JAVA_HOME` absent), les tests du moteur se construisent
  quand même et CMake indique clairement ce qui manque, au lieu d'une erreur « jni.h » obscure.

## [0.3.0] - 2026-12-20

Refonte complète : une seule base de code pour **Android et PC (Linux, Windows)**.

### Ajouté

- **Version PC** (Linux, Windows) en plus de l'APK Android, avec la même interface.
- **Séquenceur de patterns** : grille tactile, notes colorées selon la vélocité (comme
  Hydrogen), signatures (4/4, 3/4, 7/8…), résolutions 1/4 à 1/64 et triolets, zoom,
  règle d'édition vélocité / panoramique / décalage (lead-lag) / probabilité, propriétés
  par note (longueur, hauteur, note-off), remplissage et effacement de ligne, alignement
  sur la grille, patterns empilés, changement de pattern en fin de boucle.
- **Mode chanson** : séquence de patterns (plusieurs par colonne), boucle, timeline de
  tempo (changements de tempo par colonne), insertion/duplication/suppression de colonnes,
  lecture depuis n'importe quelle colonne.
- **Fichiers .h2song** : lecture des versions 0.9.3 à 2.0 d'Hydrogen, écriture au format
  1.2.7 (aller-retour sans perte) ; **.h2pattern** en lecture et écriture ;
  **.h2drumkit** en export ; sauvegarde automatique et reprise de session.
- **MIDI** : export de fichiers standard (une piste par instrument, canal 10, tempos),
  import de fichiers de batterie (une mesure = un pattern, mesures identiques partagées,
  association des notes par note MIDI puis par nom General MIDI) ; entrée MIDI temps réel
  (pads de la DR-101 en USB), apprentissage de note, filtre de canal ; **synchro d'horloge
  MIDI** (tempo, Start/Stop/Continue, position) avec réglage de décalage.
- **Mixeur** : compresseur (seuil, taux, attaque, relâchement, genou, gain, réduction
  affichée) et **réverb** (taille, amortissement, niveau, son direct, largeur, pré-délai)
  **par piste**, vu-mètres, maître avec **limiteur**, swing et humanisation (temps,
  vélocité), volume du métronome.
- **Pads 4×4** multitouche (disposition de la DR-101), vélocité selon la hauteur de frappe
  ou fixe, **enregistrement en direct** quantifié.
- **Export WAV** stéréo 44,1 / 48 / 96 kHz, 16 / 24 / 32 bits flottants, avec traîne
  réglable, répétitions, métronome facultatif et **pistes séparées** par instrument.
- **Instrument** : enveloppe ADSR, filtre passe-bas résonant, hauteur (fixe et aléatoire),
  gain, groupes d'étouffement, stop note, choix de l'échantillon (vélocité, tour de rôle,
  aléatoire), note MIDI.
- Lecture des échantillons **FLAC, OGG et AIFF** en plus du WAV ; échantillons stéréo.
- Kits **GMRockKit** et **TR808EmulationKit** fournis ; sur PC, les kits d'une installation
  d'Hydrogen sont visibles.
- Chanson de démonstration « Démo Hydrogenoid ».
- PC : ligne de commande (`--render`, `--to-midi`, `--selftest`), raccourcis clavier,
  archives portables Linux et Windows (Java inclus).
- Annuler / rétablir (200 étapes) ; tap tempo.

### Modifié

- Moteur audio entièrement réécrit (C++ partagé Android/PC), fidèle au sampler
  d'Hydrogen 1.2 : enveloppe, filtre, loi de panoramique, couches de vélocité, humanisation,
  swing, lead/lag, probabilité ; précis à l'échantillon, sans verrou dans le fil audio,
  128 voix, rééchantillonnage d'Hermite à la lecture.
- Interface réécrite en Compose, inspirée des couleurs et de la disposition d'Hydrogen,
  adaptée au téléphone (portrait/paysage) et au PC.
- Android : APK signé avec une clé de projet ; cible Android 16 (API 36), minimum Android 7.

### Corrigé

- Les panoramiques des kits au format Hydrogen 1.2 (`<pan>`) sont maintenant lus.
- Plus de mélange en mono des échantillons stéréo.
- Plus de risque de lecture de mémoire libérée lors d'un changement de kit pendant la lecture.
- Plus de craquements dus au verrou dans le fil audio ; polyphonie passée de 24 à 128 voix
  (le vol de voix, qui coupe la note la plus ancienne, devient rare).

## [0.2.3] - 2026-12-20 (base existante `blgms/hydrogenoid`)

### Corrigé

- Crash du mixer : les volumes et panoramiques des kits sont alignés sur la grille des
  sliders ; les valeurs NaN/Infinity sont remplacées.

## [0.2.2] - 2026-12-20

### Ajouté

- Import des archives `.h2drumkit` (tar.gz aux formats pax et GNU), type d'archive
  détecté d'après le contenu du fichier.

## [0.2.1] - 2026-12-20

### Ajouté

- Import de kit depuis une archive `.zip`.

### Corrigé

- Import de dossier avec des URI non standard (Waydroid, gestionnaires de fichiers tiers).

## [0.2.0] - 2026-12-20

### Ajouté

- Moteur audio natif C++/Oboe : sampler polyphonique (24 voix, 32 instruments,
  8 couches de vélocité par instrument), samples WAV PCM 16/24/32 bits et float 32.
- Lecture des kits au format Hydrogen (`drumkit.xml`).
- Pads tactiles : la vélocité dépend de la hauteur du doigt sur le pad.
- Mixer : volume, panoramique et mute par instrument, volume général.
- Kit de démonstration synthétisé, embarqué dans l'application.
- CI GitHub Actions : construction de l'APK de debug et tests unitaires.

## [0.1.0] - 2026-12-20

### Ajouté

- Socle du projet : licence GPLv2+, document de cadrage, structure Gradle Kotlin/Android.
