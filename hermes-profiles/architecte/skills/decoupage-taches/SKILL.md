---
name: decoupage-taches
title: Découper un CDC validé en cartes Kanban
description: "À ouvrir quand Yoann demande de découper un cahier des charges validé (ou une fonctionnalité cadrée) en tâches ou en cartes Kanban : tranches verticales, cartes INVEST, critères Gherkin et tests attendus sur chaque carte."
version: 1.0.0
metadata:
  hermes:
    tags: [Kanban, Découpage, User stories, Planification]
    category: productivity
---

# Découpage en cartes Kanban

Transformer un CDC validé en cartes qu'un développeur ou un agent peut prendre une par
une, sans revenir poser de questions.

Préalable : le CDC est validé et ses user stories ont des critères Gherkin (§3). Sinon,
le dire et revenir à `brainstorm-cdc` plutôt que d'inventer les critères.

## Règles de découpage

1. **Vertical, pas horizontal.** Une carte est une fine tranche qui marche de bout en
   bout, de la donnée jusqu'à l'écran. Jamais « tout le backend » puis « tout le
   frontend » : une couche seule ne se démontre pas.
2. **INVEST.** Chaque carte est Indépendante, Négociable, utile (Valorisante),
   Estimable, petite (Small) et Testable. Une carte qui échoue un de ces tests se
   redécoupe ou se fusionne ; dire laquelle et pourquoi.
3. **Taille.** Une carte tient en une PR relisible attentivement, environ 200 lignes
   modifiées, et en moins de 2 jours de travail pour un humain. Au-delà, redécouper.
4. **Ordre.** La première carte est l'essai jetable de la phase 1 du CDC (§7) quand il
   existe. Ensuite, les tranches qui débloquent le plus d'autres cartes.

## Contenu d'une carte

- Titre : l'action utilisateur, pas la couche technique.
- Renvoi au CDC (section, ex. §3.2) et à la story.
- La user story : « En tant que…, je veux… afin de… ».
- Les critères d'acceptation Gherkin repris du CDC, dont au moins un cas limite.
- Les tests attendus : unitaires pour la logique métier (la majorité), intégration pour
  les échanges entre modules (API + base), bout en bout seulement pour le parcours clé.
- Hors périmètre de la carte, si une confusion est probable.
- Dépendances : les cartes qui doivent être finies avant.

## Création sur le Kanban

Présenter d'abord la liste des cartes (titre, renvoi CDC, taille, dépendances) et la
faire valider. Ne créer les cartes avec l'outil Kanban qu'après accord, sur le board que
Yoann indique.

## Critère de sortie

Vérifier et annoncer, sans arrondir :
1. Chaque carte renvoie à une section du CDC.
2. Chaque critère d'acceptation du CDC est porté par au moins une carte.
3. Aucune carte n'est une couche technique seule.
4. Aucune carte ne dépasse la taille fixée, ou l'exception est justifiée.
