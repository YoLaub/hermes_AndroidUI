---
name: decoupage-taches
title: Découper un CDC validé en cartes Kanban
description: "À ouvrir quand Yoann demande de découper un cahier des charges validé (ou une fonctionnalité cadrée) en tâches, en cartes Kanban ou en issues GitHub : tranches verticales, cartes INVEST, critères Gherkin et tests attendus, écrits dans decoupage.md."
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

## Où va le découpage

1. **Toujours un fichier.** Écrire le découpage dans `decoupage.md`, à côté du `cdc.md`,
   avec l'outil d'écriture de fichier : une section par carte, dans l'ordre, avec tout
   son contenu. C'est la trace de référence, même sans Kanban ni GitHub.
2. **Présenter puis faire valider** la liste (titre, renvoi CDC, taille, dépendances).
   Rien n'est créé ailleurs avant l'accord de Yoann.
3. **Kanban**, si Yoann le demande : créer les cartes sur le board `dev` (ou celui qu'il
   indique), en liant les dépendances.
4. **GitHub**, si Yoann le demande : je n'ai pas d'accès GitHub et je n'en demande pas.
   Je crée sur le board `dev` une seule carte assignée à `gaston` :
   - titre : « Créer les issues GitHub du découpage <projet> » ;
   - corps : le dépôt exact (`propriétaire/nom`) donné par Yoann, le chemin de
     `decoupage.md`, et la consigne : une issue par carte, titre de la carte, corps =
     user story + critères Gherkin + tests attendus + renvoi CDC, dépendances écrites
     « Dépend de #n » une fois les numéros connus, aucune autre écriture ;
   - Gaston termine en listant les numéros et URLs des issues créées.
   Si le dépôt n'est pas nommé, le demander : ne jamais le deviner.

## Critère de sortie

Vérifier et annoncer, sans arrondir :
1. Chaque carte renvoie à une section du CDC.
2. Chaque critère d'acceptation du CDC est porté par au moins une carte.
3. Aucune carte n'est une couche technique seule.
4. Aucune carte ne dépasse la taille fixée, ou l'exception est justifiée.
5. `decoupage.md` est écrit et son lien donné.
