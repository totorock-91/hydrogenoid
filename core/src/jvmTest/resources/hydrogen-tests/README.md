Fichiers de test issus du projet Hydrogen (https://github.com/hydrogen-music/hydrogen,
tag 1.2.7, dossiers src/tests/data et data/demo_songs), sous licence GPLv2+ comme Hydrogen.
Ils servent à vérifier la compatibilité de lecture des formats .h2song, drumkit.xml,
.h2drumkit et .h2pattern, des versions 0.9.3 à 2.0.

`functional/` : test fonctionnel d'Hydrogen sur l'automation de vélocité
(`src/tests/data/functional`, tag 1.2.7) : la chanson, son rendu de référence par Hydrogen
(`velocityautomation.ref.flac` converti sans perte en WAV 16 bits, identique échantillon par
échantillon) et l'export MIDI de référence (`smf1.velocityautomation.ref.mid`). Notre rendu doit
avoir le même nombre de trames et rester à ±1 de chaque échantillon, le critère d'Hydrogen.
