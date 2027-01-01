# Changelog

Tous les changements notables du logiciel sont consignés ici.
Format inspiré de [Keep a Changelog](https://keepachangelog.com/fr/1.1.0/), numérotation
[SemVer](https://semver.org/lang/fr/). Le journal des échanges et des décisions est dans
[docs/historique.md](docs/historique.md).

## [0.8.5] - 2027-01-01

Défauts trouvés en relisant les parties du code qui ne l'avaient encore jamais été en détail (effets, MIDI,
interface), chacun reproduit puis couvert par un test. S'installe par-dessus la 0.8.4, sans rien perdre.

### Corrigé

- **Réverbération : un bout de l'ancien son revenait** quand on baissait le pré-délai à 0 pendant la
  lecture, puis qu'on le remontait.
- **Un WAV 32 bits flottant abîmé rendait toute la sortie invalide**, les autres instruments compris, et
  pendant une à deux secondes à chaque frappe si la piste avait de la réverbération. Les valeurs abîmées
  sont maintenant lues comme du silence.
- **Éditeur d'échantillons** : en glissant vite un point d'enveloppe par-dessus un autre, à la souris, on
  attrapait cet autre point, qui perdait sa place et sa hauteur.
- « 1 mesure » au singulier, dans l'écran Chanson et la fenêtre d'export.

### Modifié

- Tests : 2 de plus (121 en tout), et 10 vérifications de plus pour le moteur.

## [0.8.4] - 2026-12-26

Défauts trouvés par une revue technique complète, chacun reproduit puis couvert par un test. S'installe
par-dessus la 0.8.3, sans rien perdre.

### Corrigé

- **Un son abîmé dans un kit arrêtait l'appli** (FLAC, AIFF, OGG) : quelques octets faux dans son en-tête
  faisaient demander jusqu'à 4 Gio de mémoire, ou lire hors du son pendant la lecture (OGG). Il est
  maintenant lu pour ce qu'il contient vraiment, ou ignoré et signalé comme un fichier illisible.
- **Import MIDI hors 4/4** : chaque mesure sans note durait quatre temps. Dans un fichier en 3/4, toute la
  suite était donc décalée.
- PC : la fenêtre s'ouvre entière sur un petit écran (1280 × 800, 1366 × 768) ; le bas et la droite en
  sortaient.
- Linux, `installer.sh` : l'entrée du menu marche aussi quand le dossier personnel contient une espace, et
  une copie ratée (disque plein) laisse l'ancienne version en place.

### Ajouté

- PC : `--version`, « À propos » et le journal disent de quel commit vient le programme :
  « 0.8.4 (f8d3da2) ».

### Modifié

- Guide : ce que l'empreinte des kits en ligne garantit, et ce qu'elle ne garantit pas.
- Tests : 6 de plus (119 en tout) ; les essais de fichiers abîmés partent d'un vrai son OGG, et la lecture
  OGG et AIFF est vérifiée.

## [0.8.3] - 2026-12-24

Deux défauts de la version PC. L'appli Android ne change pas ; elle s'installe par-dessus la 0.8.2, sans
rien perdre.

### Corrigé

- **Linux : l'appli ne démarrait que sur les distributions les plus récentes** (glibc 2.43 : Fedora 44,
  Ubuntu 26.04), de la 0.5.0 à la 0.8.2 ; ailleurs, « Le moteur audio n'a pas pu être chargé ». Elle
  remarche à partir de la glibc 2.38 : Ubuntu 24.04, Debian 13, Fedora 43…
- **PC : sortie audio débranchée pendant la lecture** (carte son USB choisie dans les Préférences). Le
  son s'arrêtait pour de bon, même une fois la carte rebranchée ; sous Linux, l'appli restait en plus
  figée dès qu'on la fermait ou qu'on changeait de sortie. Le son passe maintenant sur la sortie du
  système en moins d'une seconde, comme sur Android, puis revient sur la carte dès qu'elle est
  rebranchée. De même si le serveur de son (PipeWire, PulseAudio) redémarre.
- PC : une sortie choisie qui refuse de s'ouvrir ne laisse plus l'appli muette, la sortie du système la
  remplace.

### Modifié

- Tests : 1 de plus (113 en tout), et un programme de test de la sortie audio du PC (`h2engine_device`).

## [0.8.2] - 2026-12-24

Défauts trouvés en relisant tout le code, chacun reproduit puis couvert par un test. S'installe
par-dessus la 0.8.1, sans rien perdre.

### Corrigé

- **Notes perdues ou jouées deux fois** quand la chanson est modifiée pendant la lecture (note posée,
  annulation, frappe enregistrée) et que des notes sont décalées de la grille : swing, avance, retard,
  humanisation du temps. Pendant un décompte, une modification n'en coupe plus les clics.
- **Chanson en boucle** : ajouter ou retirer une colonne pendant la lecture ne fait plus sauter la
  lecture à un autre endroit.
- **Patterns virtuels** des chansons d'Hydrogen : ils sont aussi joués en mode pattern, présents dans
  l'export MIDI (et `--to-midi`) et comptés dans la longueur des colonnes. Seule la lecture en mode
  chanson en tenait compte.
- **Kit plus petit** : le charger effaçait sans le dire les notes des instruments en trop. Ces
  instruments restent maintenant, avec leurs sons, jusqu'au dernier qui a des notes, et le message le
  précise.
- **Kit montré par un lien symbolique** : le supprimer vidait le vrai dossier. Seul le lien part.
- PC : un appareil MIDI **déconnecté à la main** se reconnecte tout seul une fois débranché puis
  rebranché.
- Horloge MIDI, mode pattern : après un changement de position suivi de Continue, la boucle repart
  aussitôt, au lieu de rester muette aussi longtemps qu'on avait joué avant.
- **Export pendant la lecture** : il travaille sur sa copie de la chanson, sans toucher à celle qui joue.

### Modifié

- **Paquet Windows** : son Java est une version précise de Temurin (21.0.13.1+2, la même que dans la
  0.8.1), refusée si son empreinte SHA-256 n'est pas la bonne. C'était « la dernière », prise sans contrôle.
- Tests : 6 de plus (112 en tout), et le double de vérifications pour le moteur (204).

## [0.8.1] - 2026-12-24

Les messages de l'appli s'affichent enfin, et les patterns faits avec l'appli de blgms sont repris à la
mise à jour.

### Ajouté

- Android : **reprise des patterns de l'appli de blgms** (son module `app/`, jusqu'à la 0.7.0 en
  préparation). Au premier lancement après une mise à jour par-dessus, ils s'ouvrent dans la chanson
  « Mes patterns », avec leur kit, leur tempo, leurs signatures et leurs noms. Son fichier est
  seulement lu, et une session déjà commencée n'est pas remplacée. Android n'accepte cette mise à jour
  que si les deux APK sont signés avec la même clé, par exemple compilés sur le même ordinateur. Celui
  des releases a sa propre clé : il ne s'installe pas par-dessus l'appli de blgms (§ 1 du guide).

### Corrigé

- **Messages invisibles** depuis la 0.3.0 : « Chanson enregistrée », DR-101 connectée ou débranchée,
  échantillons introuvables, import ou export impossible… s'effaçaient avant d'être vus. Ils restent
  maintenant quatre secondes en bas de l'écran, sans couvrir la barre de navigation.
- **Kits absents de la liste** quand leur dossier est rangé dans un autre (`drumkits/Kit/Kit`), comme
  l'appli de blgms les déballait.

### Modifié

- CI : l'émulateur Android essaie aussi la reprise des patterns.
- Tests : 7 de plus (106 en tout).

## [0.8.0] - 2026-12-24

Zoom à deux doigts, sortie mono, plein écran en paysage et barre de navigation réparée sur téléphone.
Les changements de blgms jusqu'à sa version 0.5.5 sont intégrés ; la refonte en faisait déjà
l'essentiel, ce qui manquait est repris ici. Le numéro passe de 0.5.2 à 0.8.0 pour rester au-dessus de
ceux de blgms (0.5.5, et 0.7.0 en préparation).

### Ajouté

- **Zoom en pinçant** la grille du pattern à deux doigts ; l'endroit pincé reste sous les doigts.
- **Sortie mono** : bouton **Mono** de la tranche Maître du mixeur. Gauche et droite sont mélangées, à
  l'écoute comme à l'export (pistes séparées comprises). Le réglage est gardé dans la chanson.
- Android : **plein écran en paysage** sur téléphone. La barre d'état est masquée ; un glissement
  depuis le haut de l'écran la montre.

### Corrigé

- Android : **barre de navigation abîmée**. En portrait, le haut des icônes était rogné ; en paysage, à
  côté de l'encoche, les noms des écrans étaient coupés en deux. La marge des barres du téléphone et
  de l'encoche était comptée deux fois.

### Modifié

- Fusion de `main` de blgms/hydrogenoid : son module `app/` reste remplacé par `androidApp/`, `core/`,
  `ui/` et `engine/`.
- CI : l'émulateur Android tourne l'écran pendant la lecture et vérifie qu'elle continue.
- Tests : 5 de plus (99 en tout). Sans « Mono », les exports sont identiques à l'octet près à ceux du
  code de la 0.5.2.

## [0.5.2] - 2026-12-24

Relecture complète du code : une version Windows qui s'ouvre enfin, une session qui revient toujours
telle qu'elle était, « annuler » qui agit aussi sur le son, une fermeture sans plantage et des
exports qui ne détruisent plus le fichier précédent.

### Corrigé

- **Windows : l'appli ne s'ouvrait pas**, depuis la première version PC (0.3.0). Deux bibliothèques
  différentes portent le même nom de fichier et une seule restait dans l'archive ; la ligne de
  commande, qui n'en a pas besoin, marchait et cachait le défaut.

Chansons et session :

- **Reprise après un arrêt brutal** (appli tuée par le système, coupure de courant) : selon le
  moment, une chanson pouvait revenir sous le fichier d'une autre, et l'écraser à l'enregistrement
  suivant ; ou une sauvegarde automatique plus ancienne que le fichier était reprise à sa place.
  La chanson, son fichier et la sauvegarde automatique restent maintenant toujours d'accord.
- **Session perdue** : fermer l'appli avant la fin de son démarrage remplaçait la session précédente
  par une chanson vide, et les dernières modifications faites avant une fermeture pouvaient être
  ignorées au retour. Une sauvegarde automatique illisible est mise de côté au lieu d'être écrasée.
- **Sauvegarde automatique** : elle attendait 2,5 s de calme, donc rien n'était écrit tant que les
  modifications s'enchaînaient. Elle a maintenant lieu au plus tard après 10 s.
- **Import MIDI** : un fichier dont aucune note ne correspond au kit ne vide plus la chanson, et un
  fichier abîmé qui annonce des milliers de mesures est refusé (1500 au plus) au lieu de remplir la
  mémoire.
- **Noms** : deux patterns qui ne diffèrent que par des espaces autour du nom n'étaient plus
  distingués dans la séquence ; le kit d'une chanson n'était pas retrouvé pour la même raison ; un
  caractère invisible collé dans un nom rendait le fichier illisible par Hydrogen.

Son et édition :

- **Annuler et rétablir** ramenaient à l'écran les réglages d'un instrument, du compresseur et de la
  réverb, mais pas dans le son.
- **Pattern choisi** : en déplacer, copier ou supprimer un autre changeait le pattern joué ou les
  patterns empilés. La sélection suit maintenant ses patterns, à l'annulation aussi.
- **Kits** : changer de kit (ou annuler) pendant un chargement pouvait laisser l'ancien dans le
  moteur ; un réglage fait pendant ce temps était perdu.
- **Enregistrement en direct** : armer l'enregistrement sans rien jouer ajoutait une étape vide à
  « annuler » et vidait « rétablir ».
- **Éditeur d'échantillon** : le repère de début restait bloqué, celui de la boucle étant au même
  endroit à l'ouverture. Voir « Modifié ».
- **Barre d'espace** : taper une espace dans un champ de texte lançait ou arrêtait la lecture (PC).

Exports et kits :

- **Export annulé ou raté (PC)** : il détruisait le fichier du même nom. Le nouveau ne prend sa
  place qu'une fois complet.
- **Nom avec un point** (« Démo v1.2 ») : l'extension manquait. Elle est ajoutée, avec une
  confirmation si ce fichier existe déjà.
- **Raison d'un échec** (disque plein, dossier protégé…) affichée, pour tous les exports.
- **Pistes séparées** : elles portent le nom actuel des instruments, et un export raté ne laisse
  plus de dossier incomplet. Sur Android, elles allaient dans un dossier invisible : l'option n'y est
  plus proposée.
- **Emoji dans un nom de fichier ou de dossier** : échantillons introuvables, export écrit sous un
  autre nom.
- **Kits en ligne** : un nom contenant « % » faisait échouer le téléchargement ; deux entrées à la
  même adresse fermaient l'appli. Les restes d'un import ou d'un téléchargement interrompu sont
  effacés après un jour, et n'apparaissent plus parmi les kits.
- `--render` ignorait le volume des composants du kit.

Plantages :

- **Fermer pendant un travail** (export, chargement d'un kit, note MIDI reçue) : l'appli l'arrête
  d'abord.
- **Programme invisible (Linux)** : après la fermeture de la fenêtre, il restait parfois en mémoire
  sans jamais finir. Lancé sans écran, il s'arrête aussi au lieu de rester bloqué.
- **Chansons très longues** : l'éditeur ne pouvait pas les afficher (quelques centaines de mesures
  toutes différentes suffisaient sur un téléphone).
- Tempo « NaN » tapé au clavier.
- Android : lecture arrêtée aussitôt lancée ; appli rouverte aussitôt après avoir été quittée (elle
  restait sans moteur ni sélecteur de fichiers) ; entrée MIDI déconnectée pendant son ouverture, qui
  restait ouverte.

### Modifié

- **Android : nouvelle clé de signature**, la précédente ayant été perdue. Android refuse d'installer
  cette version par-dessus une plus ancienne : exporter d'abord ses chansons et ses kits, désinstaller,
  puis installer (marche à suivre au § 1 du guide). Les prochaines s'installeront par-dessus celle-ci.
- **Éditeur d'échantillon** : les repères se prennent par leur poignée, début et fin dans la moitié
  haute, boucle dans la moitié basse, comme dans Hydrogen ; l'un pousse les autres. **Appliquer et
  écouter** joue la couche dès qu'elle est rechargée, et ne recharge rien si rien n'a changé.
- **Supprimer une chanson** demande confirmation.
- CI : le paquet Windows est essayé sur un vrai Windows, fenêtre ouverte et refermée.
- Tests : 40 de plus (94 en tout). Les 33 qui peuvent s'exécuter sur la 0.5.1 y échouent tous ; les
  corrections propres à Android n'ont que la relecture et l'émulateur de la CI.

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
