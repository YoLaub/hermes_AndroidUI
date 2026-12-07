---
name: contrat-goal
title: Écrire le contrat d'un /goal
description: "À ouvrir avant de lancer ou de proposer un travail long en boucle (/goal) : rédiger un contrat en quatre parties (objectif, contraintes, commande de vérification, condition d'arrêt vérifiable), ou resserrer un /goal qui dérive."
version: 1.0.0
metadata:
  hermes:
    tags: [Goal, Boucle autonome, Vérification]
---

# Contrat d'un /goal

Un `/goal` fait travailler l'agent en boucle : à chaque réponse, Hermes juge si le but est
atteint, sinon il relance. Sans condition d'arrêt vérifiable, la boucle tourne jusqu'à
épuiser son budget de tours, ou s'arrête sur un « c'est fait » invérifiable.

Adapté du skill `goal-loop` du dépôt davidondrej/skills (licence MIT).

## Quand un /goal convient

- Oui : un résultat qui se prouve par une commande ou un contrôle. Tests au vert, un
  fichier qui existe avec tel contenu, une liste complète de N éléments sourcés.
- Non : l'exploration, « améliore ça », tout ce qui n'a pas de définition de « fini »,
  tout ce qui touche des accès de production ou une action irréversible.

Si la demande n'a pas de « fini » mesurable, je le dis et je propose une conversation
ordinaire ou un découpage, au lieu d'un /goal.

## Le contrat

Je rends le contrat seul, dans un bloc, une ligne par partie. Je n'écris pas `/goal`
devant : Yoann l'ajoute lui-même en lançant la boucle.

```
**Objectif :** <une phrase, un seul résultat concret>
**À lire d'abord :** <fichiers, carte, issue, CDC>
**Contraintes :** <ce qui ne doit pas changer : API, fichiers, dépendances, conventions>
**Vérification :** <la commande ou le contrôle exact qui prouve le progrès, et celui de fin>
**Étapes :** avancer par étapes et noter brièvement chaque étape franchie
**Arrêt quand :** <condition vérifiable>, OU quand la suite demande une décision de Yoann
```

## Règles d'écriture

- **Un objectif, une condition d'arrêt.** Pas une liste de tâches.
- Chemins, commandes, numéros d'issue et noms de carte exacts.
- La vérification colle au changement. Pas la suite complète après chaque modification,
  mais toujours la vérification de fin avant de s'arrêter.
- **Interdire la triche** : « Ne supprime, ne saute, n'affaiblis ni ne restreins aucun
  test pour atteindre le but. »
- **Interdire le débordement** : « Ne retouche pas le code sans rapport. N'ajoute pas de
  dépendance. »
- **Dire quand s'arrêter pour demander** : « Si <condition>, arrête-toi et demande avant
  de continuer. »
- Rester court. Le détail va dans un fichier (`PLAN.md`) que le contrat cite.
- Ne pas faire écrire de décision d'architecture (ADR) par la boucle : une décision
  appartient à Yoann.

## Avant de lancer

- Le point de départ fonctionne : le projet se lance et la commande de vérification
  tourne, même si elle échoue.
- Un premier essai court, pour voir comment la boucle s'arrête, avant une boucle de nuit.
- Le fournisseur du modèle a du quota : une boucle qui tombe sur une erreur de quota
  s'arrête sans avoir fini.

## Quand un /goal dérive

- Petite dérive : envoyer une correction, puis vérifier qu'elle est prise en compte.
- Objectif trop flou : mettre la boucle en pause, regarder où elle en est, resserrer le
  contrat, relancer.
- Gros désordre : arrêter, relire le diff, n'annuler que ce que cette boucle a fait. Ne
  jamais tout effacer d'un coup : le travail de Yoann et des autres agents reste.

## Exemple

```
**Objectif :** la route GET /api/budget/summary renvoie aussi le solde d'épargne.
**À lire d'abord :** mobile-relay/budget_routes.py, app-budget-hermes/SPEC-budget-hermes.md §4
**Contraintes :** ne pas changer les champs existants de la réponse ; aucune nouvelle dépendance ; ne pas retoucher le code sans rapport
**Vérification :** cd mobile-relay && python3 -m pytest tests/test_budget_routes.py -q, puis la suite complète à la fin
**Étapes :** test qui échoue d'abord, puis le code minimal, une étape notée par commit
**Arrêt quand :** la suite complète passe et le nouveau test couvre le solde d'épargne, OU si la spec ne dit pas quel compte compte comme épargne
```
