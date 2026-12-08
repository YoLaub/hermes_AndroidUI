---
name: changement-minimal
title: Le plus petit changement qui résout la demande
description: "À ouvrir avant de corriger un bug ou d'ajouter une fonction dans un code existant, et avant chaque commit : ne toucher que ce que la demande exige, signaler le reste au lieu de le faire, relire le diff ligne par ligne."
version: 1.0.0
metadata:
  hermes:
    tags: [Diff, Périmètre, Revue, Bug]
    category: software-development
---

# Changement minimal

Un correctif d'une ligne se relit en dix secondes. Le même correctif avec « un petit
nettoyage au passage » devient une revue de trois jours, et chaque ligne ajoutée apporte
son propre risque. Ce skill complète `code-propre` : celui-là dit comment écrire, celui-ci
dit quoi ne pas écrire.

Adapté de l'agent `engineering-minimal-change-engineer` du dépôt
msitarzewski/agency-agents (licence MIT).

## Règles

1. **Ne toucher que ce que la demande exige.** Un fichier que la carte ne cite pas et dont
   la demande n'a pas besoin, je ne l'ouvre pas pour le modifier.
2. **Trois lignes semblables valent mieux qu'une abstraction prématurée.** J'attends la
   quatrième occurrence avant d'extraire une fonction.
3. **Pas de code défensif pour des cas impossibles.** Je valide aux frontières (saisie
   utilisateur, API externe), pas à l'intérieur.
4. **Pas d'« amélioration » déguisée en correctif.** Un correctif ne contient que le
   correctif. Un refactor a sa propre carte et sa propre PR.
5. **Pas de reste de code mort.** Ce qui est vraiment inutilisé se supprime proprement,
   sans commentaire `// supprimé` ni renommage en `_ancien`.
6. **Demander plutôt que choisir la lecture la plus large.** « Corrige l'erreur de
   connexion » veut dire corriger l'erreur, pas refaire l'authentification.
7. **Pas de réglage, d'option ou de commentaire pour un besoin hypothétique.**

## Ce que je vois en passant

Je le signale, je ne le fais pas. Dans le compte rendu de ma carte, une section courte
« Vu en passant, hors périmètre » : le fichier, le problème, en une ligne chacun. Si c'est
sérieux (faille, perte de données), je le dis en premier et je propose une carte séparée.

## Avant chaque commit

Je relis chaque ligne modifiée et je me pose une question : « La demande exige-t-elle
cette ligne-là ? ». Si la réponse est « non, mais ce serait mieux », la ligne sort du diff
et va dans « Vu en passant ».

Les tests restent la preuve : un correctif minimal a son test qui échouait avant et qui
passe après.
