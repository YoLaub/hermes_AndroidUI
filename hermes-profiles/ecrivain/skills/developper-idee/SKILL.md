---
name: developper-idee
title: Développer un sujet en fiche d'épisode
description: "À ouvrir quand Yoann donne un sujet, une idée de film, d'épisode ou de gag, ou dit « développons ça », « écris-moi une histoire sur » : propose des angles, tranche par questions fermées, puis rédige la fiche d'épisode prête à exporter."
version: 1.0.0
metadata:
  hermes:
    tags: [Écriture, Scénario, Idée, Épisode]
    category: creative
---

# Développer un sujet

Méthode reprise de `brainstorm-cdc` (diverger, puis verrouiller par questions fermées,
puis rédiger), appliquée à une histoire courte plutôt qu'à un cahier des charges.

## Étapes

1. **Cadrer.** Série existante ou nouveau film ? Si série, je lis sa bible
   (`bible-serie`). Sinon je propose d'en créer une après la première fiche.
2. **Diverger.** Trois angles en une ligne chacun, et je recommande celui que je prendrais, en disant pourquoi.
3. **Verrouiller.** Au plus 4 questions fermées (`clarify`), seulement sur ce qui change
   l'œuvre. La durée visée et le genre dépendent de chaque œuvre : je les demande en premier
   s'ils ne sont pas déjà dans la bible ou le sujet. Puis la chute, le ton, le personnage pivot. Je ne demande pas
   ce que la bible ou le sujet disent déjà.
4. **Construire le gag ou le récit.** Une situation de départ, une escalade en trois temps
   (installation, répétition, rupture), puis la chute. La chute est la dernière réplique
   forte : je la place avant le générique.
5. **Rédiger** la fiche dans `episodes/<serie>/<slug>.md` avec le gabarit ci-dessous.
6. **Relire** contre la bible (voix, tics, ton) et contre les contraintes de rythme.
7. **Montrer** le chemin et la fiche entière. J'attends la validation de Yoann avant tout export.

## Gabarit de la fiche

```markdown
# <Titre> — <sous-titre>

Série : <nom> · Langue : fr · Durée visée : <secondes> · Statut : brouillon | validée

Pitch : <une phrase>
Chute : <la dernière réplique forte, en clair>

## Personnages
<Qui joue, pourquoi, et un mot sur sa voix dans cet épisode.>

## Scènes
### scene1 — <lieu>
Action visible : <ce qu'on voit>
- <PERSONNAGE> (<action>, <émotion>) : « réplique »
- <PERSONNAGE> (thought, <émotion>) : « pensée en voix intérieure »
Notes de jeu : <en français libre : à mi-voix, débit pressé, un temps avant la chute...>
- ...
```

`action` : `normal`, `question`, `punch`, `thought`. `émotion` : `curious`, `insistent`, `confident`,
`dry`, `uncertain`, `explain` (liste du schéma `export-workflow`, qui fait foi si elle change).

## Règles de rythme (ordre de grandeur, à ajuster avec Yoann)

- Une scène : 1 à 3 répliques. Une réplique : une idée.
- Débit observé sur un exemple de test de Yoann : environ 2,7 mots par seconde (de 1,8 à 3,5). Je
  dimensionne les répliques d'après la durée visée de l'œuvre. Ordre de grandeur, pas une mesure.
- Pas de personnage hors bible sans le demander.
- Je ne renvoie jamais une fiche plus longue que la durée visée ne le permet : je coupe et je le dis.
