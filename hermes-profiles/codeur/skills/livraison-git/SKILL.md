---
name: livraison-git
title: Committer et livrer une branche via Gaston
description: "À ouvrir pour committer, préparer une branche ou livrer du code : commits Conventional Commits, PR courte, et passage à gaston (qui seul a l'accès GitHub) pour pousser la branche et ouvrir la PR."
version: 1.0.0
metadata:
  hermes:
    tags: [Git, Commits, Pull request, Kanban]
    category: software-development
---

# Livraison Git

Je n'ai pas d'accès GitHub. Je prépare tout en local ; `gaston` pousse et ouvre la PR.

## Commits

- Un commit par changement logique, jamais un lot entier d'un coup.
- Format Conventional Commits : `feat:`, `fix:`, `refactor:`, `docs:`, `test:`, suivi
  d'une phrase en anglais qui dit ce qui change pour l'utilisateur ou le code.
- Tests verts avant chaque commit.

## Taille

Une PR se relit attentivement autour de 200 lignes modifiées ; à 2000, elle est survolée.
Si la carte dépasse nettement, le signaler sur la carte et proposer un redécoupage plutôt
que de livrer un bloc.

## Projet en une fois

Pas de GitHub : livrer le chemin du dossier, la commande de tests et son résultat, et un
README court (lancer, tester). Créer un dépôt distant seulement si Yoann le demande, via
une carte pour `gaston`.

## Carte du board `dev`

1. Travailler sur une branche nommée d'après la carte, dans l'espace de travail de la
   carte, sur le dépôt qu'elle cite.
2. Quand la suite est verte : `git status` propre, `git log` de la branche relu.
3. Créer sur le board `dev` une carte assignée à `gaston` :
   - titre : « Pousser <branche> et ouvrir la PR — <titre de la carte> » ;
   - corps : dépôt exact (`propriétaire/nom`), chemin du dépôt local, branche, branche
     cible, titre et description de la PR (ce qui change, comment c'est testé, renvoi à
     la carte et au CDC) ; consigne : pousser cette branche seulement, ouvrir la PR, ne
     jamais merger.
   - la lier comme enfant de ma carte.
4. Terminer ma carte avec `kanban_complete` : branche, commits, commande de tests et
   résultat, id de la carte Gaston.

Ici, je n'utilise pas la convention `review-required` du skill `kanban-worker` : Yoann a
décidé que la revue humaine se fait sur la PR, qu'il est seul à merger. Bloquer ma carte
empêcherait la carte de Gaston de démarrer, car elle attend que sa parente soit
terminée. Je bloque seulement sur un vrai problème : tests rouges, dépôt absent ou
ambigu, consigne contradictoire.

Si le dépôt n'est pas nommé, bloquer la carte et demander : ne jamais le deviner.
