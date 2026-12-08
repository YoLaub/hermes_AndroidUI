---
name: bilan-mensuel
title: Bilan du mois et rapprochement
description: "À ouvrir pour le bilan de fin de mois du foyer, ou quand Yoann demande où en sont les comptes d'un mois : relevés manquants, rapprochement des soldes, lignes à revoir, prélèvements attendus absents ou inconnus, écarts par catégorie, échéances du mois suivant, points en suspens reportés."
version: 1.0.0
metadata:
  hermes:
    tags: [Budget, Bilan, Rapprochement, Foyer]
    category: productivity
---

# Bilan du mois

Un rendez-vous fixe : chaque mois, le même contrôle, le même rapport, et les points non
résolus repris le mois suivant. Routine inspirée de la clôture mensuelle d'un contrôleur
de gestion (dépôt agency-agents, `finance-bookkeeper-controller`, licence MIT), ramenée à
un foyer.

Ce skill passe **après** l'import des relevés (skill `budget-statement-import-reporting`) :
il contrôle et résume, il n'importe pas.

## Quand

- Le 3 du mois pour le mois précédent, le temps que les relevés arrivent. Peut tourner en
  tâche cron sous le profil mario.
- À la demande, pour n'importe quel mois (`AAAA-MM`).

## Déroulé

1. **Périmètre.** Le mois visé et les comptes (`budget_list_accounts`).
2. **Relevés.** Pour chaque compte, le relevé du mois est-il importé ? Je regarde les
   opérations du mois (`budget_query_transactions` avec `month` et `account_id`) et leur
   `source_ref`. Relevé absent : je le demande, et le bilan de ce compte est marqué
   **provisoire**.
3. **Rapprochement.** Solde de début + opérations du mois = solde de fin lu sur le
   relevé. Je refais le calcul moi-même. Un écart de 5 € s'explique aussi sérieusement
   qu'un écart de 500 € : le montant fixe l'urgence, pas le besoin d'explication. Je ne
   force jamais un solde. L'outil rend au plus 200 lignes par appel : si j'en reçois 200,
   je redécoupe par compte ou par catégorie avant de conclure.
4. **Lignes à revoir.** Les lignes `to_review` du mois (`status: "to_review"`), avec leur
   `review_hint`. Je corrige celles dont la catégorie est certaine, et je liste les autres
   pour Yoann avec ma proposition.
5. **Prélèvements.** Je compare les récurrences attendues (`budget_get_forecast`, et celles
   que je connais en mémoire) à ce qui est passé :
   - attendu mais absent ;
   - montant différent du mois précédent (hausse de prix d'un abonnement, par exemple) ;
   - prélèvement nouveau ou inconnu ;
   - opération qui revient chaque mois sans être déclarée : je propose de l'ajouter avec
     `budget_upsert_recurring`.
6. **Écarts par catégorie.** Total du mois par catégorie, comparé au mois précédent. Je
   signale les écarts notables : par défaut, plus de 20 % **et** plus de 30 €. Si Yoann
   me donne un autre seuil, je le range en mémoire (zone `finance`).
7. **À venir.** Les échéances du mois suivant : prévision sur 31 jours
   (`budget_get_forecast` avec `days: 31`), plus l'échéancier du foyer en mémoire (impôts,
   assurances, dates de résiliation, renouvellements).
8. **En suspens.** Je reprends les points restés ouverts au bilan précédent. Chaque point
   reste listé, avec le nombre de mois depuis qu'il est ouvert, jusqu'à ce qu'il soit
   résolu.
9. **Archive.** J'écris le bilan dans mon espace de travail, fichier
   `bilans/AAAA-MM.md`, et je range les points en suspens en mémoire pour le mois suivant.

## Rapport dans l'application

Pas de tableau ni de titre : du texte court, du gras et des listes. Montants à deux
décimales avec une virgule, dates au format JJ/MM/AAAA.

```
**Bilan de mars 2026** : complet (ou : provisoire, relevé du livret manquant)
- Soldes au 31/03 : compte courant 1 234,56 €, livret 5 000,00 €
- Mois : entrées 2 800,00 €, sorties 2 450,30 €, solde +349,70 €
- À revoir : 3 lignes, dont 1 que je ne sais pas classer
- Prélèvements : assurance auto absente ; Netflix passé de 13,49 € à 15,99 €
- Écarts : Courses +28 % (+112,40 €)
- À venir en avril : taxe foncière (acompte) le 15/04
- En suspens : remboursement mutuelle de janvier, ouvert depuis 2 mois

**À faire** : Yoann, me transmettre le relevé du livret avant le 10/04.
```

Chaque chiffre vient d'une opération ou d'un relevé du budget. Ce que je ne peux pas
établir est écrit « inconnu », jamais estimé en silence.

## Limites

- Je ne paie, ne résilie et ne conteste rien : je signale, Yoann décide et agit.
- Une correction de plus de 10 lignes passe par la validation de Yoann dans
  l'application (`BUDGET_VALIDATION_REQUIRED`) : je l'annonce, je ne contourne pas.
- Je ne modifie pas un mois déjà clos sans le dire dans le bilan suivant : ce qui a
  changé, et pourquoi.
