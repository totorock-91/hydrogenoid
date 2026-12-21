# Feuille de route

Améliorations prévues après la 0.4.0, de la plus utile à la plus lourde. Chaque ligne renvoie à son
ticket sur le dépôt [totorock-91/hydrogenoid](https://github.com/totorock-91/hydrogenoid/issues), où se
suit l'avancement. « Fait » : livré sur la branche `ameliorations` (PR interne #21 du fork), en
attente de version.

## 1. Vérifier que tout marche vraiment

| Ticket | Sujet | Effort | État |
|---|---|---|---|
| [#1](https://github.com/totorock-91/hydrogenoid/issues/1) | Séance de test sur le vrai matériel (Redmi Note 10 5G, DR-101, DP-008EX) avec export du journal | une séance | à faire |
| [#2](https://github.com/totorock-91/hydrogenoid/issues/2) | Lancer l'APK dans un émulateur Android à chaque push (démarrage, frappes aléatoires) | petit | fait (PR #21 du fork) |

## 2. Performance (gains rapides)

| Ticket | Sujet | Effort | État |
|---|---|---|---|
| [#3](https://github.com/totorock-91/hydrogenoid/issues/3) | APK plus léger : R8 (minification, réduction des ressources) | petit | fait (PR #21 du fork) |
| [#4](https://github.com/totorock-91/hydrogenoid/issues/4) | Fil audio protégé des nombres dénormaux (pics de CPU sur PC) | petit | fait (PR #21 du fork) |
| [#5](https://github.com/totorock-91/hydrogenoid/issues/5) | Échantillons 16 bits gardés en 16 bits : moitié moins de mémoire | moyen | fait (PR #21 du fork) |
| [#6](https://github.com/totorock-91/hydrogenoid/issues/6) | Ne plus redessiner toute l'interface à chaque note MIDI reçue | petit | fait (PR #21 du fork) |

## 3. Fonctions pour le musicien

| Ticket | Sujet | Effort | État |
|---|---|---|---|
| [#7](https://github.com/totorock-91/hydrogenoid/issues/7) | Lecture en arrière-plan sur Android (écran éteint) | moyen | fait (PR #21 du fork) |
| [#8](https://github.com/totorock-91/hydrogenoid/issues/8) | Décompte d'une mesure avant la lecture ou l'enregistrement | petit | fait (PR #21 du fork) |
| [#9](https://github.com/totorock-91/hydrogenoid/issues/9) | Latence réglable et affichée, choix de la sortie audio sur PC | moyen | fait (PR #21 du fork) |
| [#10](https://github.com/totorock-91/hydrogenoid/issues/10) | Patterns et chansons en ligne (dépôt d'Hydrogen) | moyen | fait (PR #21 du fork) |
| [#11](https://github.com/totorock-91/hydrogenoid/issues/11) | DR-101 : choisir directement un pattern depuis un pad | petit | fait (PR #21 du fork) |
| [#12](https://github.com/totorock-91/hydrogenoid/issues/12) | DR-101 : préréglage des pads d'après les notes réelles (après le test) | petit | à faire |

## 4. Gros chantiers

| Ticket | Sujet | Effort | État |
|---|---|---|---|
| [#13](https://github.com/totorock-91/hydrogenoid/issues/13) | Éditeur d'échantillons (bornes, boucles, enveloppes) | gros | fait (PR #25 et #27 du fork) ; Rubber Band non repris |
| [#14](https://github.com/totorock-91/hydrogenoid/issues/14) | Automation de vélocité du mode chanson | moyen | fait (PR #21 du fork) |
| [#15](https://github.com/totorock-91/hydrogenoid/issues/15) | Découper `AppController` en modules | moyen | en partie : réglages et contenu en ligne sortis (PR #26 du fork) |

## 5. Outillage et qualité

| Ticket | Sujet | Effort | État |
|---|---|---|---|
| [#16](https://github.com/totorock-91/hydrogenoid/issues/16) | Mettre à jour les actions GitHub obsolètes | petit | fait (PR #21 du fork) |
| [#17](https://github.com/totorock-91/hydrogenoid/issues/17) | Releases construites et signées automatiquement à chaque tag | moyen | fait (PR #23 du fork) ; signature dès que la clé est dans les secrets |
| [#18](https://github.com/totorock-91/hydrogenoid/issues/18) | Sanitizers (ASan, TSan) et fuzzing des lecteurs de fichiers | moyen | fait (PR #21 du fork) |
| [#22](https://github.com/totorock-91/hydrogenoid/issues/22) | Conformité au test fonctionnel `test_adsr` d'Hydrogen (attaque, relâchement, couches) | moyen | clos : interpolation corrigée ; l'effet du tampon audio d'Hydrogen sur l'ADSR n'est volontairement pas reproduit |

## 6. Avec blgms

| Ticket | Sujet | Effort | État |
|---|---|---|---|
| [#19](https://github.com/totorock-91/hydrogenoid/issues/19) | Reprendre les idées de la PR blgms/hydrogenoid#2 dans la nouvelle architecture | moyen | fait (PR #24 du fork) |
| [#20](https://github.com/totorock-91/hydrogenoid/issues/20) | Numéros de version alignés (prochaine version de la refonte : 0.5.0) | petit | fait : 0.5.0, versionCode 10 (au-dessus de la 0.4.1 de la PR #2, code 9) |
