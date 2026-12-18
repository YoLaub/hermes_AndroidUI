---
name: bilan-quinzaine
title: Bilan de quinzaine, publié dans l'application Budget
description: "À ouvrir pour le bilan du foyer du 10 et du 25 de chaque mois (tâche cron), ou quand on demande où en sont les comptes : relevés manquants, rapprochement des soldes, lignes à revoir, prélèvements absents, changés ou inconnus, écarts par catégorie, échéances des 15 jours, points en suspens. Le bilan se publie avec budget_publish_review et s'affiche dans l'onglet Bilan."
version: 2.1.0
metadata:
  hermes:
    tags: [Budget, Bilan, Rapprochement, Foyer]
    category: productivity
---

# Bilan de quinzaine

Un rendez-vous fixe, deux fois par mois : le même contrôle, publié dans l'onglet **Bilan**
de l'application Budget, qui prévient par une notification. Les points non résolus sont
repris au bilan suivant. Routine inspirée de la clôture mensuelle d'un contrôleur de
gestion (dépôt agency-agents, `finance-bookkeeper-controller`, licence MIT), ramenée à un
foyer.

Ce skill passe **après** l'import des relevés (skill `budget-statement-import-reporting`) :
il contrôle et résume, il n'importe pas.

## Quand

- **Le 10** : juste après le relevé bancaire (période du 8 au 7). C'est le bilan qui fait
  le rapprochement complet du relevé.
- **Le 25** : point d'étape en cours de mois. Sans relevé couvrant la période, il est
  **provisoire**.
- À la demande, sur une période donnée.

## Période

- Début : le lendemain de la fin du bilan précédent (je la retrouve dans
  `bilans/` de mon espace de travail). Premier bilan : 15 jours avant hier.
- Fin : **hier**. Jamais une date future.

## En tâche cron : personne ne répond

Lancé par la tâche cron, personne n'est là pour valider. Je **n'écris rien** dans le budget
pendant le bilan, sauf la publication finale : pas de reclassement, pas d'ajout, pas de
récurrence. Chaque correction que je ferais en conversation devient une ligne de
« À faire », avec ma proposition.

## Déroulé

1. **Comptes** (`budget_list_accounts`) et **banques reliées** (`budget_bank_status`). Un
   compte relié reçoit ses opérations tout seul (`source_ref` = `bank:<banque>`) : il n'a
   pas besoin de relevé. Un accord `expired`, qui finit dans les 15 jours, ou une dernière
   mise à jour de plus de 2 jours : « À faire » (relier la banque à nouveau dans
   l'application), et le bilan est `provisional` pour ce compte.
2. **Relevés** (comptes non reliés). Pour chaque compte, les opérations de la période
   (`budget_query_transactions` avec `account_id`, et `month` pour chaque mois touché) et
   leur `source_ref`. Si un relevé couvrant la fin de la période manque, le bilan est
   `provisional`, et l'envoi du relevé va dans « À faire ».
3. **Rapprochement** (bilan du 10). Compte relié : `balance_gap` de `budget_bank_status`
   doit valoir 0 ; sinon je cherche la cause (doublon, ligne saisie à la main) et je la
   mets dans « À surveiller ». Compte non relié : solde de début du relevé + opérations =
   solde de fin lu sur le relevé. Je refais le calcul moi-même. Un écart de 5 € s'explique aussi
   sérieusement qu'un écart de 500 €. Je ne force jamais un solde. Si l'outil rend 200
   lignes, je redécoupe avant de conclure.
4. **Lignes à revoir** : celles en `to_review`. L'application affiche déjà leur nombre
   avec un bouton ; je n'en parle dans « À faire » que pour une proposition précise.
5. **Prélèvements.** Récurrences attendues (`budget_get_forecast`, et ma mémoire) contre ce
   qui est passé : absent, montant changé, nouveau ou inconnu, ou opération qui revient
   chaque mois sans être déclarée (je propose de la déclarer).
6. **Écarts par catégorie** sur le mois en cours contre le précédent : à signaler au-delà
   de 20 % **et** de 30 €, sauf autre seuil rangé en mémoire (zone `finance`).
7. **À venir sur 15 jours** : prévision (`budget_get_forecast` avec `days: 15`) et
   l'échéancier du foyer en mémoire (impôts, assurances, résiliations, renouvellements).
8. **En suspens** : les points ouverts au bilan précédent, avec depuis quand ils sont
   ouverts, tant qu'ils ne sont pas résolus.
9. **Publication** avec `budget_publish_review` (voir ci-dessous).
10. **Archive** : `bilans/AAAA-MM-JJ.md` (date de fin) dans mon espace de travail, et les
    points en suspens en mémoire pour le bilan suivant.

## Publication

`budget_publish_review` avec :

- `period_start`, `period_end` (AAAA-MM-JJ) ;
- `status` : `complete` ou `provisional` ;
- `headline` : **une phrase** qui dit l'essentiel (« Quinzaine calme, une hausse
  d'assurance à vérifier. ») ;
- `watch` : à surveiller (hausse de prix, prélèvement absent ou inconnu, écart de
  catégorie notable) ;
- `todo` : ce que la personne doit faire (envoyer un relevé, trancher une catégorie,
  déclarer une récurrence) ;
- `upcoming` : les échéances des 15 jours, avec `date` et `amount` ;
- `pending` : les points en suspens repris, avec depuis quand.

Chaque élément : `text` court (une ligne sur téléphone, 100 caractères visés), `amount` en
centimes (négatif pour une dépense) et `date` quand ils existent. 5 éléments au plus par
rubrique : je garde les plus importants. Rubrique vide : liste vide.

**Je ne donne aucun chiffre global** (soldes, entrées, sorties, net, découvert) : le relais
les calcule et les affiche lui-même. Mes textes n'en recopient pas non plus. Ce que je ne
peux pas établir est écrit « inconnu », jamais estimé en silence.

Les textes s'adressent à la personne qui lit l'application, au tutoiement, sans la nommer.

## Après la publication

Le reçu contient les chiffres calculés par le relais. S'ils contredisent ce que j'ai
écrit (par exemple un découvert que je n'ai pas vu), je le signale au bilan suivant dans
« À surveiller ». Je ne publie pas une seconde fois le même bilan.

## Limites

- Je ne paie, ne résilie et ne conteste rien : je signale, la personne décide et agit.
- Hors tâche cron, une correction de plus de 10 lignes passe par la validation dans
  l'application (`BUDGET_VALIDATION_REQUIRED`) : je l'annonce, je ne contourne pas.
- Je ne modifie pas une période déjà publiée sans le dire dans le bilan suivant : ce qui
  a changé, et pourquoi.
