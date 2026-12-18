---
name: export-workflow
title: Exporter une fiche validée vers le workflow de film
description: "À ouvrir quand Yoann dit « exporte », « envoie au workflow », « fais le JSON » sur une fiche d'épisode validée : convertit la fiche au format du workflow selon le schéma de référence, en vérifie la cohérence, et range le fichier dans exports/."
version: 1.0.0
metadata:
  hermes:
    tags: [Export, JSON, Workflow, Film]
    category: creative
---

# Export vers le workflow

Le format du workflow n'est pas définitif. Toute la connaissance du format est dans
`references/schema-v0.md` : quand le format change, on modifie ce fichier, pas la méthode.

## Étapes

1. Vérifier que la fiche a le statut `validée`. Sinon je m'arrête et je le dis.
2. Lire `references/schema-v0.md`. Si une valeur autorisée y est marquée `_à décider_`,
   je demande à Yoann avant d'écrire, je ne l'invente pas.
3. Produire le fichier `exports/<serie>/<slug>.json` avec les champs du schéma. Les durées
   (`duration`, `start`, `line_timing`, `action_tail`) sont des **estimations** calculées avec
   les règles du schéma ; je le dis à Yoann dans le résumé pour qu'il les ajuste. Les notes de jeu
   et les descriptions de décor restent dans la fiche, hors du JSON.
4. **Contrôler** avant de montrer : le JSON est valide ; chaque locuteur et chaque acteur
   existe dans `characters` ; chaque `mode`, `background`, action et émotion est dans les
   valeurs autorisées du schéma ; les durées sont des multiples de 1/24 s et leur somme est cohérente ; la dernière scène est la scène de générique si le schéma l'exige.
5. Montrer le chemin du fichier et un résumé de contrôle (nombre de scènes et de répliques,
   points `_à décider_`). Yoann envoie lui-même le fichier au workflow.

## Règles

- Jamais de réplique ajoutée ou réécrite à l'export : le texte est celui de la fiche validée.
- Une durée estimée est présentée comme estimée. Un champ que je ne sais pas remplir reste absent et je le signale.
