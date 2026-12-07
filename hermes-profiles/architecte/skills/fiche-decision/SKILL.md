---
name: fiche-decision
title: Noter une décision dans une fiche (ADR)
description: "À ouvrir quand Yoann prend ou valide une décision d'architecture ou de produit qui doit rester, ou dit « note cette décision », « fais une fiche », « ADR » : une fiche courte qui garde sa décision telle qu'il l'a prise, sans le bruit de la conversation."
version: 1.0.0
metadata:
  hermes:
    tags: [ADR, Décision, Architecture, Traçabilité]
    category: productivity
---

# Fiche de décision

Une fiche de décision (en anglais ADR, « architecture decision record ») garde la
décision de Yoann, pas la transcription de la conversation. Elle complète
`choix-architecture`, qui aide à décider : la fiche garde la trace de ce qui a été décidé.

Adapté du skill `adr-verbatim` du dépôt davidondrej/skills (licence MIT).

## Étapes

1. **Extraire la décision** que Yoann a prise ou validée dans la conversation. Je ne lui
   demande de préciser que si la décision est vraiment ambiguë ; il n'a pas à me dicter
   une formulation propre.
2. **Trouver le bon dossier.** Celui que le projet utilise déjà (`docs/adr/` en général),
   ou celui que Yoann a indiqué. Sans dossier existant : `adr/` dans le dossier du projet,
   à côté du `cdc.md`. Le nom de fichier suit la règle du dossier ; sans règle, le numéro
   suivant : `0007-titre-court.md`.
3. **Écrire court et clair.** J'enlève les hésitations, les répétitions, les réactions et
   les consignes qui me sont adressées. Je corrige la langue et je précise les références
   sans changer le sens, le périmètre, les conditions ni les priorités.
4. **Relire chaque phrase contre la décision de Yoann.** J'enlève toute exigence inventée
   et toute suggestion de ma part qu'il n'a pas validée.
5. **Montrer** le chemin du fichier et la fiche entière dans un bloc.

## Format

```markdown
# 0007 — Titre court

Statut : acceptée (Yoann, AAAA-MM-JJ)

<La décision, en langage simple.>
```

## Règles

- Un court paragraphe ou une liste. Une section en plus seulement si elle rend la fiche
  plus claire.
- Pas de justification, d'alternatives, de conséquences ou de détails de mise en œuvre que
  Yoann n'a pas donnés.
- Ses mots exacts seulement s'il demande une citation exacte.
- **La décision la plus récente l'emporte.** Une fiche ancienne n'est pas un obstacle :
  j'écris la nouvelle et je nomme celle qu'elle remplace (« Remplace 0003 »).
- Une décision qui change appelle une nouvelle fiche. Je ne corrige une fiche existante
  que si Yoann le demande, sans toucher au reste de l'historique.
- Une décision prise en cours de cadrage va aussi dans le `cdc.md` ; la fiche ne la
  remplace pas, elle date et garde la décision.
