# Hydrogenoid — guide d'utilisation

Hydrogenoid est une boîte à rythmes compatible avec [Hydrogen](http://hydrogen-music.org) :
mêmes kits (`.h2drumkit`), mêmes chansons (`.h2song`), mêmes patterns (`.h2pattern`), même
moteur de jeu (couches de vélocité, swing, humanisation…). Elle fonctionne sur Android et sur
PC (Linux, Windows), avec une interface pensée pour le tactile.

---

## 1. Installation

### Android (Android 7 ou plus récent ; pensé pour un Redmi Note 10 5G sous Android 13)

1. Copiez `Hydrogenoid-0.8.5-android.apk` sur le téléphone (câble USB, mail, cloud…).
2. Ouvrez-le depuis le gestionnaire de fichiers. Android demande d'autoriser l'installation
   d'applications de cette source : acceptez (Paramètres › Applications › Accès spéciaux ›
   Installer des applications inconnues, sur MIUI).
3. Lancez **Hydrogenoid**. Au premier lancement, les kits GMRockKit et TR808 sont installés.

Les mises à jour s'installent par-dessus : vos chansons sont conservées.

**Exception : venir de la 0.5.1 ou d'une version plus ancienne.** Depuis la 0.5.2, l'appli est signée
avec une nouvelle clé (la précédente a été perdue), et Android refuse de l'installer par-dessus. Il
faut désinstaller l'ancienne, ce qui **efface ses chansons et ses kits**. Avant, dans l'ancienne
version :

1. pour chaque chanson à garder : l'ouvrir, puis menu ☰ › **Exporter le .h2song…** ;
2. pour chaque kit importé ou modifié : onglet **Kit** › **Exporter** (les kits fournis et les kits en
   ligne se réinstallent).

Désinstallez alors l'ancienne version, installez la nouvelle, puis remettez les kits d'abord
(onglet **Kit** › **Importer .h2drumkit / .zip**), les chansons ensuite (menu ☰ › **Ouvrir…** ›
**Importer un fichier .h2song…**). Les préférences et les pads de la DR-101 sont à régler de nouveau.

**Venir de l'appli de blgms** (dépôt `blgms/hydrogenoid`, avant la refonte). Si Android accepte la mise à
jour par-dessus, vos patterns s'ouvrent au premier lancement dans la chanson **Mes patterns**, avec
leur kit et leur tempo ; les kits importés restent dans l'onglet **Kit**. Il faut pour cela que les
deux APK soient signés avec la même clé, par exemple compilés sur le même ordinateur. L'APK des
releases a sa propre clé : Android demande alors de désinstaller l'ancienne appli, ce qui **efface ses
patterns et ses kits**.

L'application n'utilise Internet que pour les **kits en ligne** (§ 7) et les **patterns et chansons en
ligne** (§ 8), quand vous les demandez.

### Linux (dont Bazzite)

```sh
tar -xzf Hydrogenoid-0.8.5-linux-x64.tar.gz
./Hydrogenoid/installer.sh          # facultatif : copie dans ~/.local/opt + entrée de menu
./Hydrogenoid/bin/Hydrogenoid       # ou lancer depuis le menu des applications
```

Aucun paquet système n'est nécessaire (Java est inclus) ; il faut la glibc 2.38 ou plus récente (Ubuntu
24.04, Debian 13, Fedora 43…). Données : `~/.local/share/hydrogenoid`.
Si Hydrogen est installé (paquet, Flatpak ou `~/.hydrogen`), ses kits apparaissent dans
l'onglet **Kit** avec la mention « Hydrogen ».

### Windows

Décompressez `Hydrogenoid-0.8.5-windows-x64.zip`, puis double-cliquez sur
`Hydrogenoid\Hydrogenoid.bat`. Données : `%APPDATA%\Hydrogenoid`.

---

## 2. L'écran principal

**Barre de transport** (en haut) :

| Bouton | Rôle |
|---|---|
| ☰ | Menu : nouvelle chanson, ouvrir, enregistrer, exports (WAV, .h2song, MIDI), imports, MIDI et DR-101, pads de la DR-101, kits en ligne, patterns et chansons en ligne, journal de session, préférences |
| ■ | Arrêt et retour au début |
| ▶ / ❚❚ | Lecture / pause |
| ● | Enregistrement en direct (pads, contrôleur MIDI) |
| Pattern / Chanson | Mode de lecture : le pattern sélectionné en boucle, ou toute la séquence |
| Boucle | Mode chanson : recommence au début à la fin de la séquence |
| Métronome | Clic à chaque temps (accentué sur le premier) |
| − 120 + | Tempo (touchez la valeur pour la saisir) ; **TAP** : tapez le tempo |
| ↶ ↷ | Annuler / rétablir (200 étapes) |

**Onglets** (en bas sur téléphone en portrait, à gauche sinon) : **Pattern**, **Chanson**,
**Pads**, **Mixeur**, **Kit**. Sur un grand écran (PC, tablette), l'onglet Pattern affiche la
chanson au-dessus du pattern, comme dans Hydrogen. Sur un téléphone en paysage, la barre d'état
d'Android est masquée pour gagner de la hauteur : un glissement depuis le haut de l'écran la montre.

Raccourcis PC : `Espace` lecture/pause, `Ctrl+Z` / `Ctrl+Y` annuler/rétablir, `Ctrl+S` enregistrer.

---

## 3. Éditer un pattern

- **Toucher une case** ajoute une note (vélocité 0,8), toucher une note l'efface.
- **Appui long sur une note** : vélocité, panoramique, décalage (avance/retard), probabilité,
  longueur, hauteur, note-off.
- **Règle** sous la grille : glissez verticalement sur les barres pour régler la vélocité,
  le panoramique, le décalage ou la probabilité des notes de l'instrument sélectionné.
  Repliez-la avec « Règle » pour gagner de la place (téléphone en paysage).
- Les notes sont colorées comme dans Hydrogen : blanc (doux) → bleu → noir → rouge (fort).
- **Taille** : signature du pattern (4/4, 3/4, 7/8…) ; **Grille** : résolution (1/4 à 1/64,
  triolets) ; zoom : les loupes, ou deux doigts qui pincent la grille.
- **Nom de l'instrument** (colonne de gauche) : touchez pour l'écouter ; appui long pour
  remplir la ligne (chaque temps, croche, double croche), l'effacer, ou apprendre sa note MIDI.
- **M / S** : mute / solo de l'instrument.
- Boutons **+ / copier / poubelle** : nouveau pattern, dupliquer, supprimer. Menu ⋮ : renommer,
  effacer, aligner sur la grille, mode « patterns empilés », import/export `.h2pattern`.

En lecture, choisir un autre pattern le fait démarrer à la fin du pattern en cours (comme Hydrogen).

---

## 4. Construire la chanson

Onglet **Chanson** : chaque ligne est un pattern, chaque colonne une mesure.

- Touchez une case pour placer ou retirer un pattern (plusieurs patterns peuvent jouer ensemble).
- Touchez la **règle** (numéros de colonnes) pour lire à partir de cette colonne ;
  **appui long** pour insérer, dupliquer ou supprimer une colonne, ou placer un **changement de
  tempo** (activez « Timeline » pour qu'ils soient pris en compte).
- Appui long sur un nom de pattern : renommer, dupliquer, supprimer, déplacer.
- Passez en mode **Chanson** dans la barre de transport pour jouer la séquence.

---

## 5. Pads et enregistrement en direct

Onglet **Pads** : 16 pads numérotés comme sur la DR-101 (le pad 1 en bas à gauche). La force
dépend de l'endroit où vous frappez (haut = fort, bas = doux) ou d'une **vélocité fixe**. Avec
plus de 16 instruments (GMRockKit en a 18), les boutons **1–16 / 17–18** changent de page ; la
DR-101 joue la page affichée. Le bouton **DR-101** (vert quand elle est branchée) ouvre le
réglage de ses pads (§ 9). Chaque frappe reçue de la DR-101 fait clignoter le pad à l'écran.

Pour enregistrer : activez ●, puis lancez la lecture (mode Pattern) et jouez ; les frappes sont
calées sur la grille choisie dans l'éditeur de pattern. Pour garder le groove exact du jeu,
décochez « Caler la prise sur la grille » dans ☰ › Préférences : les frappes sont alors gardées
au tick près (1/192 de ronde), comme dans Hydrogen sans quantification. Toute la prise s'annule
en une fois (↶).
Quand ● est armé, la lecture démarre après un **décompte** d'une mesure (un clic par temps,
« Décompte 4, 3, 2, 1 » dans l'affichage de position) : réglable à aucun, 1 ou 2 mesures dans
☰ › **Préférences…**. Sans enregistrement, pas de décompte : rien ne part en trop vers
l'enregistreur multipiste.

**Latence** : ☰ › Préférences › **Sortie audio** affiche la latence de sortie estimée et les
décrochages depuis le lancement. Un tampon plus petit rend les pads (et la DR-101) plus réactifs ;
si le son craque et que les décrochages augmentent, prenez un tampon plus grand. Sur Android le
réglage s'applique tout de suite ; sur PC la sortie est rouverte (court silence), et on y choisit
aussi le périphérique de sortie (carte son USB, HDMI…). S'il est débranché pendant la lecture, le son
passe sur la sortie du système, puis revient sur lui dès qu'il est rebranché. Sur PC,
PipeWire/PulseAudio impose souvent sa propre taille de tampon : la latence affichée est celle
réellement obtenue.

---

## 6. Mixeur et effets

Chaque tranche : **FX**, panoramique, fader (double-touche = 0 dB), vu-mètre, **M**, **S**,
écoute ▶. Le bouton **FX** ouvre les effets de la piste :

- **Compresseur** : seuil, taux, attaque, relâchement, genou, gain de compensation, avec la
  réduction de gain affichée en direct.
- **Réverb** : taille de la pièce, amortissement, niveau d'effet, son direct, largeur stéréo,
  pré-délai.

La tranche **Maître** contient le volume général, le **limiteur** (évite la saturation en
sortie et à l'export), **Mono** (gauche et droite mélangées, à l'écoute comme à l'export), le
**swing**, l'**humanisation** (temps et vélocité) et le volume du métronome. Le limiteur, Mono et les
réglages d'effets sont enregistrés dans le `.h2song` (Hydrogen les ignore sans erreur).

---

## 7. Kits et instruments

Onglet **Kit** :

- **Importer .h2drumkit / .zip** : les kits d'Hydrogen s'importent tels quels (WAV, FLAC, OGG,
  AIFF). **Importer un dossier** : un dossier contenant un `drumkit.xml`.
- **Charger** remplace les sons de la chanson ; les notes sont gardées (le 1er instrument du
  nouveau kit reprend les notes du 1er de l'ancien, etc.). Si le nouveau kit a moins d'instruments,
  ceux de l'ancien qui dépassent restent, avec leurs sons, jusqu'au dernier qui a des notes. Pour les
  retirer, effacez leurs lignes (**Effacer la ligne**, dans chaque pattern), puis chargez le kit à
  nouveau.
- **Exporter** crée un `.h2drumkit` réutilisable dans Hydrogen.
- **Kits en ligne d'hydrogen-music.org…** (aussi dans le menu ☰) : la liste des kits publiés
  par le projet Hydrogen (une cinquantaine : acoustiques, boîtes à rythmes Roland/Boss, électro…),
  avec taille, auteur, licence et recherche. **Télécharger et installer** récupère le kit, vérifie
  son empreinte (SHA-256 publiée par Hydrogen) puis l'installe ; **Charger** le met dans la
  chanson. Au-delà de 50 Mo, une confirmation est demandée (préférez le Wi-Fi). La liste reste
  consultable hors connexion (dernière liste téléchargée).
- **Instrument** : note MIDI (+ Apprendre), gain, hauteur, sensibilité à la vélocité, stop note,
  groupe d'étouffement (charleston ouverte/fermée), choix de l'échantillon (vélocité, tour de
  rôle, aléatoire), enveloppe ADSR, filtre passe-bas résonant, liste des couches.
- **Éditer** (sur une couche) ouvre l'**éditeur d'échantillon**, comme celui d'Hydrogen :
  sur la forme d'onde, glissez par le haut les repères de début (vert) et de fin (rouge), par le bas
  celui de la boucle (jaune) ; l'un pousse les autres ; choisissez le sens de la boucle (avant,
  arrière, aller-retour) et le nombre de passages en plus ; dessinez une enveloppe de volume ou de
  panoramique sur le résultat (toucher : ajouter un point, glisser : le déplacer, appui long : le
  retirer). **Appliquer et écouter** fait entendre la
  couche ; **Annuler les changements** revient à l'état d'ouverture (↶ marche aussi). Les réglages
  sont enregistrés dans la chanson et relus par Hydrogen.

---

## 8. Fichiers : Hydrogen et MIDI

- **Ouvrir…** : chansons de l'application, ou import d'un `.h2song` (Hydrogen 0.9 à 2.0) ou d'un
  fichier MIDI. Les échantillons sont retrouvés par le nom du kit : installez d'abord le kit
  utilisé par la chanson.
- **Enregistrer** : dans l'application. **Exporter le .h2song…** : pour l'ouvrir dans Hydrogen
  sur PC (format 1.2.7).
- **Exporter en MIDI…** : une piste par instrument, notes de batterie General MIDI sur le canal 10
  (note MIDI de chaque instrument), tempo, changements de tempo et patterns virtuels inclus.
- **Importer un fichier MIDI…** : chaque mesure devient un pattern, les mesures identiques
  partagent le même pattern ; les notes sont associées aux instruments par leur note MIDI, puis
  par leur nom (kick, snare, hat…). Les notes sans instrument sont signalées.
- **Patterns et chansons en ligne…** : la bibliothèque partagée par les utilisateurs d'Hydrogen
  (environ 280 patterns et 26 chansons : rock, funk, bossa, valse…). **Ajouter** place un pattern
  dans la chanson ; les patterns prévus pour le kit de la chanson sont en tête de liste (« Kit de
  la chanson »). Un pattern prévu pour un autre kit place ses notes par numéro d'instrument, comme
  dans Hydrogen. **Ouvrir** charge une chanson (elle est copiée dans les chansons de
  l'application) ; toutes utilisent GMRockKit, fourni avec l'appli. Chaque fichier est contrôlé
  avec l'empreinte publiée avant d'être utilisé.

Une chanson ouverte ou enregistrée pour la première fois ne remplace jamais une autre chanson
du même nom : elle prend un numéro (« Nom (2) »). Avant de remplacer une chanson modifiée
(nouvelle chanson, ouverture), l'appli propose de l'**enregistrer** ; rien n'est remplacé si l'enregistrement échoue. La sauvegarde automatique
protège aussi votre travail : à la réouverture, la session reprend là où elle en était.

---

## 9. Utiliser la Swissonic DR-101 comme contrôleur

La DR-101 envoie ses **16 pads** en MIDI par son port **USB-C**. D'après son manuel, c'est tout
ce qu'elle envoie : pas d'horloge, pas de Start/Stop, pas de boutons ni de potentiomètres en
MIDI, et elle n'a pas d'entrée MIDI (Hydrogenoid ne peut pas la piloter). Ses pads deviennent
donc ceux d'Hydrogenoid : ils jouent les sons de l'appli et peuvent la piloter.

**Brancher** : téléphone ↔ DR-101 par un câble USB-C ↔ USB-C (ou un adaptateur OTG) ; PC : câble
USB. La DR-101 est **connectée automatiquement** (message « DR-101 connectée », bouton DR-101 vert
dans l'onglet Pads) ; au débranchement, l'appli le signale. Si la DR-101 ne s'allume pas ou se
déconnecte toute seule, mettez-lui des piles (4 × AA) : le téléphone l'alimente mal en OTG.

**Sans réglage**, chaque pad joue l'instrument dont la note MIDI correspond, comme dans Hydrogen
(les kits fournis suivent la norme General MIDI : 36 grosse caisse, 38 caisse claire, 42
charleston fermée…).

**Pads appris (conseillé)** : menu ☰ › **Pads de la DR-101…** (ou bouton DR-101 de l'onglet Pads)
› **Apprendre les 16 pads**, puis frappez sur la DR-101 les pads 1 à 16, dans l'ordre indiqué par
le pad allumé (1 = en bas à gauche). Ensuite, chaque pad de la DR-101 joue le pad de l'écran de
même numéro, quel que soit le réglage « MIDI Out Map » de la DR-101. Vous entendez le son à chaque
pad appris ; **Passer**, **Précédent**, **Terminer** et **Annuler** guident l'apprentissage.

**Piloter l'appli depuis la DR-101** : dans **Pads de la DR-101…**, touchez un pad et choisissez
son action : Lecture / pause, Arrêt, Enregistrement (lance aussi la lecture), Tap tempo,
Métronome, Pattern suivant, Pattern précédent, ou **Jouer un pattern** précis (choisi dans la
liste) : comme dans Hydrogen, le pattern démarre à la fin de celui en cours, et la lecture se lance
si elle était arrêtée (en mode pattern). De quoi arranger un morceau en direct depuis la DR-101.
Le pad affiche alors l'action, aussi sur l'écran Pads. Exemple pour enregistrer des prises sans toucher le téléphone : pad 13 = Enregistrement,
pad 16 = Lecture / pause.

**MIDI et DR-101…** (menu ☰) : liste des entrées, connexion automatique, canal (laissez « Tous »),
et **moniteur MIDI** : chaque message reçu, le nombre de notes, et la ligne **Horloge**. Lancez un
rythme sur la DR-101 : si « Horloge : aucune reçue » reste affiché, elle n'émet pas d'horloge et
la synchronisation (curseurs « Suivre le tempo… ») ne servira qu'avec un autre appareil MIDI.

---

## 10. Sortir une piste stéréo vers l'enregistreur (TASCAM DP-008EX)

### A. En direct par les entrées A et B (le plus simple)

- **Câble** : mini-jack stéréo 3,5 mm (prise casque du téléphone, ou sortie du PC) → deux jacks
  mono 6,35 mm : gauche dans **INPUT A**, droite dans **INPUT B** (entrées jack ligne,
  −10 dBV nominal). Sélecteur MIC/LINE–GUITAR de l'entrée A sur **MIC/LINE**.
- Sur le DP-008EX, prenez les entrées externes (pas les micros intégrés), affectez A → piste 1 et
  B → piste 2 (deux pistes en même temps au maximum), puis panoramique piste 1 à gauche, piste 2
  à droite.
- Pour n'occuper qu'une piste : bouton **Mono** (tranche Maître du mixeur), et un seul des deux jacks
  suffit, dans l'entrée A.
- Volume du téléphone vers 70–80 %, gain des entrées pour des crêtes vers −12 dBFS ; gardez le
  **limiteur** du maître actif.
- Mode avion / Ne pas déranger pour éviter les bruits de notification.
- La lecture continue **écran éteint** ou appli en arrière-plan : une notification « Hydrogenoid —
  lecture » (bouton **Arrêter**) l'indique. Sur Xiaomi (MIUI), réglez la batterie de Hydrogenoid sur
  « Pas de restrictions » (Paramètres › Applications › Hydrogenoid › Économiseur de batterie) pour
  qu'elle ne soit jamais coupée pendant une prise. L'écran reste allumé pendant la lecture, sauf si
  vous désactivez ce réglage dans ☰ › Préférences. Les touches lecture/pause d'un casque Bluetooth
  ou d'un clavier pilotent aussi la lecture.
- Pour caler la prise sur un projet existant, lancez la lecture en même temps que l'enregistrement,
  ou enregistrez un compte au métronome sur une piste à part.

### B. Par fichier WAV (prise sans câble ni souffle)

1. Menu ☰ › **Exporter l'audio (WAV)…**
   - mode **Chanson** : toute la séquence ; mode **Pattern** : le pattern répété N fois ;
   - **Fréquence** : **44,1 kHz** (par défaut) ou 48 kHz ; **16 bits**. Le DP-008EX n'importe
     que du **44,1 kHz / 16 bits** : gardez 44,1 kHz pour lui ;
   - **Traîne** : durée gardée après la fin pour les résonances (0 = coupe pile sur la mesure) ;
   - **Aussi une piste par instrument** (sur PC) : un WAV par instrument en plus, dans un dossier
     `…_pistes` à côté du fichier (noms courts du type `01KICK.WAV`, avec `PISTES.TXT` qui donne
     l'instrument de chaque fichier).
2. Le nom proposé fait **8 caractères au plus** (ex. `DEMOHYDR.wav`) : le DP-008EX ignore les
   noms plus longs ou accentués.
3. Branchez le DP-008EX au PC en USB (en mode MULTI TRACK), copiez le fichier dans le dossier
   **WAVE** de sa carte SD, débranchez proprement, puis utilisez sa fonction d'**import de piste**
   (IMPORT TRACK) vers **deux pistes vides** (un fichier stéréo occupe une paire de pistes). Le
   fichier commence exactement au premier temps et se place au début du morceau.

Sur PC, la même chose en ligne de commande :
`Hydrogenoid --render chanson.h2song DEMOHYDR.wav --rate 44100 --tail 3` (44,1 kHz / 16 bits par défaut ;
mode chanson comme l'export d'Hydrogen, `--mode pattern` pour le premier pattern).

Le fichier s'arrête au même endroit que l'export d'Hydrogen (dès que plus rien ne sonne) ; la
traîne réglée est un maximum. Avec une réverb, celle-ci s'éteint entièrement.

---

## 11. Journal de session (pour signaler un problème)

Hydrogenoid tient un **journal** de chaque session : démarrage (téléphone, version d'Android,
sortie audio), branchements de la DR-101 et notes reçues, chansons ouvertes et enregistrées,
exports, téléchargements de kits, erreurs, décrochages audio, et plantages éventuels.

- Menu ☰ › **Journal de session…** : les dernières lignes (filtre « Problèmes seulement »).
- **Journal détaillé** : consigne chaque note MIDI reçue (utile pour un souci avec la DR-101).
- **Exporter…** : enregistre les 10 dernières sessions dans un fichier texte, à envoyer pour
  analyse. Les 15 dernières sessions sont gardées sur l'appareil, rien n'est envoyé tout seul.
- Fichiers sur PC : `~/.local/share/hydrogenoid/logs` (Linux), `%APPDATA%\Hydrogenoid\logs`
  (Windows).

---

## 12. Limites connues de la version 0.8.5

- Zoom en pinçant : essayé avec des doigts simulés, pas encore sur un vrai téléphone.
- Éditeur d'échantillon : l'étirement Rubber Band d'Hydrogen n'est ni proposé ni joué (signalé
  dans le journal).
- Les effets LADSPA d'Hydrogen ne sont pas joués (remplacés par le compresseur et la réverb par
  piste). L'automation de vélocité du mode chanson est jouée et exportée (WAV, MIDI) comme dans
  Hydrogen, mais pas encore modifiable dans l'interface.
- Les patterns virtuels d'Hydrogen (un pattern qui en déclenche d'autres) sont joués et exportés, mais
  ne se modifient pas encore dans l'interface.
- Les composants multiples par instrument (Hydrogen 1.x) sont joués ensemble avec leurs volumes ;
  ces volumes ne sont pas encore réglables dans l'interface.
- DR-101 : ses boutons et potentiomètres (tempo, volume, Start/Stop) n'envoient pas de MIDI ; seuls
  ses pads pilotent l'appli. Non testé avec l'appareil réel (le moniteur MIDI et le journal
  permettent de vérifier ce qu'elle envoie).
- Kits en ligne : la liste et certains kits sont servis en HTTP non chiffré (le site d'Hydrogen
  n'a pas de certificat HTTPS valide). L'empreinte publiée repère un fichier abîmé, pas un fichier
  remplacé : quelqu'un qui contrôle le réseau (Wi-Fi public…) pourrait changer la liste et l'empreinte.
- Le swing n'est pas plafonné comme dans Hydrogen (qui le sature aux tempos lents).
- Enveloppe ADSR : dans Hydrogen, une attaque ou un déclin réglés dépendent de la taille de son
  tampon audio (une note qui commence au milieu d'un tampon a son attaque déjà entamée).
  Hydrogenoid applique l'enveloppe exacte : sur ces instruments seulement, le début des notes
  peut différer légèrement d'Hydrogen. Les kits fournis (attaque et déclin à zéro) sonnent pareil.
