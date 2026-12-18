# Budget Hermes : spécification de développement (v0)

Nom de travail. Maquettes : canvas « Budget Hermes » (planche Concept + 9 écrans). Les montants des maquettes sont des données d'exemple.

## 1. Principe

L'agent saisit, l'utilisateur consulte.

- L'appli est en **lecture seule** sur les données financières (opérations, comptes, récurrences, objectifs).
- **Exception : les catégories** sont de la configuration, modifiables dans l'appli ou par le chat.
- **Exception : classer une opération.** Depuis toute liste d'opérations (Non classé, une catégorie, « Tout voir »), l'utilisateur choisit la catégorie d'une opération ou corrige celle de Mario (ou en crée une). Seule la catégorie change, le statut passe à `ok`, l'écriture est annulable (`actor = user`). Décidé le 2026-12-02. Il peut aussi marquer une opération comme **virement entre ses comptes** (`kind = internal_transfer`, sans catégorie, statut `ok`), décidé le même jour.
- Le **chat** est relié au profil Hermes `mario` (l'assistant comptable du foyer) et c'est le seul point d'écriture des données financières.
- Chaque ligne a une **origine** (toi, hermes, import) et un **statut** (ok, à vérifier). Toute modification d'Hermes est **annulable**.

## 2. Périmètre

**v1** : comptes courant et épargne, EUR uniquement, usage solo, saisie par message, photo de ticket, import de relevé (CSV/PDF), prévisions 30 jours, objectifs d'épargne, catégories gérables.

**Hors v1** : synchro bancaire, multi-devises, budget partagé, crédits (4e filtre), notifications push par un serveur (la notification du bilan vient d'une vérification périodique de l'appli, voir §7).

## 3. Architecture

```
Toi (message, photo, relevé, mail transféré)
  -> Hermes, profil mario (lit, catégorise, écrit via outils MCP du relais)
    -> mobile-relay : module budget, base budget.db (même VPS qu'Hermes)
      -> API de lecture /api/budget/* du relais
        -> Appli (Aperçu, À venir)
Onglet Agent = même conversation que le profil Hermes (lecture + écriture)
```

Décisions (voir §10) :
- Les données vivent dans le relais `mobile-relay`, module budget à part (`budget_*.py`), base SQLite séparée `budget.db` dans le même volume. Le protocole `mobile-control/1` n'est pas modifié.
- Les outils d'écriture sont exposés à Mario par l'endpoint MCP existant du relais (`/mcp`), le profil étant déduit du jeton. Mario n'est pas ajouté à `profile_policy.py` : aucun accès au contrôle mobile.
- Le chat de l'app passe par la WebUI (login existant, profil `mario`) ; les données budget passent par le relais avec un jeton budget dédié.
- APK séparé (`:budget`) dans le projet Gradle `android-app/`, code commun (réseau, SSE, auth, secrets) extrait dans `:hermes-core`. App métier dédiée à Mario, sans le reste du client Hermes.
- Le téléphone ne garde qu'un cache de lecture.

## 4. Modèle de données

Montants en **centimes (entier)**, devise EUR. Dates en ISO 8601. Tous les objets ont `id`, `created_at`, `updated_at`.

**account**
- `name`, `type` (`checking` | `savings`), `opening_balance`

**category**
- `name`, `color` (une des 6 couleurs du design), `description` (lue par Hermes à chaque classification), `monthly_budget` (nullable), `archived`
- `parent_id` (nullable) : le groupe de la catégorie, lui-même une catégorie (ex. Alimentaire et Vêtements dans Courses, Assurances dans Charges fixes). Un seul niveau : un groupe n'est pas dans un groupe, et une catégorie qui en contient d'autres reste en haut. Supprimer un groupe remet ses catégories en haut ; le fusionner les confie à la cible si elle est en haut. Décidé le 2026-12-05

**transaction**
- `account_id`, `date`, `amount` (négatif = dépense), `label`
- `category_id` (nullable tant que non classée)
- `kind` (`normal` | `internal_transfer`)
- `source` (`user` | `hermes` | `import`), `source_ref` (id du message, fichier ou ticket)
- `status` (`ok` | `to_review`)
- `review_hint` (texte du doute d'Hermes, ex. « Santé ou Beauté ? »)

**recurring**
- `label`, `amount`, `day_of_month`, `category_id`, `account_id`, `active`

**goal**
- `name`, `target_amount`, `due_date`, `saved_amount`, `account_id`

**category_rule**
- `match` (libellé ou motif), `category_id`. Règles ponctuelles, ex. « Pharmacie → Santé ».

**review** (bilan de quinzaine de Mario, gardé tel que publié, hors `change_log` : ni annulable ni modifiable)
- `period_start`, `period_end`, `status` (`complete` | `provisional`), `headline` (une phrase)
- `figures` (JSON calculé par le relais à la publication : soldes de chaque compte à `period_end`, entrées, sorties et net de la période hors virements internes, opérations à revoir, net du bilan précédent, point bas et découvert de la prévision à 15 jours)
- commentaires de Mario, 10 au plus par rubrique, chacun `{text, amount?, date?}` : `watch` (à surveiller), `todo` (à faire), `upcoming` (échéances des 15 jours), `pending` (en suspens)
- Décidé le 2026-12-08

**change_log** (historique et annulation)
- `change_group_id`, `actor` (`user` | `hermes`), `entity`, `entity_id`, `before` (JSON), `after` (JSON), `created_at`, `undone_at`

## 5. Contrat de l'agent

### Outils exposés à Hermes

| Outil | Effet |
|---|---|
| `add_transaction` | crée une opération (source `hermes`) |
| `update_transaction` | modifie montant, date, libellé, catégorie, statut |
| `add_transactions_from_import` | crée un lot (relevé, ticket). Une ligne déjà présente sur le compte (même date, même montant, même libellé à la casse et aux espaces près) est ignorée, une fois par exemplaire : renvoyer un relevé n'ajoute rien, et le reçu compte les lignes ignorées (`skipped`). Pour un relevé bancaire, Mario donne aussi `opening_balance` et `closing_balance` (ensemble ou aucun) : si la somme des lignes ne fait pas leur différence, rien n'est écrit et l'erreur `INVALID_ARGUMENTS` donne l'écart (une ligne manque ou est mal lue). Décidé le 2026-12-05 |
| `create_category` | crée une catégorie avec description |
| `update_category` | renomme, change description, couleur, budget, groupe (`parent_id`, `null` pour le sortir) |
| `merge_categories` | fusionne N catégories en une, reclasse les opérations |
| `delete_category` | supprime avec reclassement vers une catégorie cible |
| `reclassify` | reclasse un lot d'opérations selon un filtre |
| `upsert_recurring`, `upsert_goal` | gèrent récurrences et objectifs |
| `add_category_rule` | règle ponctuelle |
| `undo(change_group_id)` | annule un groupe de modifications |
| `list_categories`, `query_transactions`, `get_forecast` | lecture |
| `upsert_account` | crée ou modifie un compte (ajout : aucun outil de la v0 ne créait les comptes) |
| `list_accounts` | lecture : comptes avec identifiant, type et solde du jour (ajout : sans lui, Mario ne retrouve pas l'identifiant d'un compte sans opération) |
| `publish_review` | publie le bilan de quinzaine : Mario ne donne que la période, le statut, la phrase de tête et ses commentaires ; le relais calcule les chiffres. `period_end` ne peut pas être dans le futur. Lancé le 10 et le 25 de chaque mois par une tâche cron du profil `mario`. Décidé le 2026-12-08 |
| `confirm(confirmation_id)` | réservé à l'appli (route `POST /confirmations/:id`) : exécute, une fois et dans les 30 minutes, l'écriture gelée ; jamais exposé à Mario |

Sur le relais, chaque outil porte le préfixe `budget_` (ex. `budget_add_transaction`), n'est listé et utilisable que pour le profil `mario`. `get_forecast` arrive avec l'étape 6.

### Règles d'autonomie

- **Écriture directe** puis annulable : ajout d'opération, correction d'une opération, création de catégorie, mise à jour de description.
- **Validation dans le chat** avant d'agir : toute suppression, toute fusion, tout lot de **plus de 10 lignes** (reclassement inclus ; pour un import, seules les lignes nouvelles comptent). La demande affiche l'impact (nombre d'opérations, période, montant) et deux boutons Valider / Annuler.
  Mécanisme : l'outil n'écrit rien, gèle l'écriture exacte côté relais (pour un reclassement : la liste des opérations visées) et répond `BUDGET_VALIDATION_REQUIRED` avec `confirmation_id` et l'impact. **Seul l'utilisateur confirme**, par les boutons Valider / Refuser de l'appli, qui lisent l'impact gelé sur le relais (`GET /pending`) : Mario n'a pas d'outil de confirmation.
- Chaque réponse qui écrit renvoie un **reçu** : ce qui a changé, nombre de lignes, bouton Annuler (`undo` du `change_group_id`).

### Codes d'erreur des outils budget

Les outils budget réutilisent `INVALID_ARGUMENTS` (arguments mal formés) et `PROFILE_DENIED` (profil autre que `mario`) de `MOBILE_CONTROL_SPEC.md`, et n'ajoutent que ces cinq codes, propres au budget (le protocole `mobile-control/1` n'est pas modifié) :

| Code | Quand |
|---|---|
| `BUDGET_NOT_FOUND` | L'opération, la catégorie, le compte ou l'objet visé n'existe pas |
| `BUDGET_VALIDATION_REQUIRED` | Suppression, fusion ou lot de plus de 10 lignes : rien n'est écrit, la réponse porte l'impact (nombre d'opérations, période, montant) à faire valider dans le chat |
| `BUDGET_UNDO_REFUSED` | Groupe inconnu, déjà annulé, purgé (90 jours), ou une modification plus récente en dépend |
| `BANK_LINK_EXPIRED` | Synchronisation bancaire (`SPEC-bank-sync.md`) : l'accord donné à la banque est expiré, révoqué ou fermé ; il faut relier la banque à nouveau. Décidé le 2026-12-18 |
| `BANK_UNAVAILABLE` | Synchronisation bancaire : la banque ou Enable Banking ne répond pas ou refuse pour une autre raison (délai, limite de lectures, erreur de leur côté) ; réessayer plus tard. Décidé le 2026-12-18 |

### Contexte injecté à chaque classification

La liste des catégories avec leurs descriptions, les règles `category_rule`, et la liste des opérations `to_review` récentes. Quand Hermes doute, il écrit `status = to_review` et pose la question en une phrase avec des réponses rapides (boutons).

### Création d'une catégorie par le chat

1. L'utilisateur écrit « Crée la catégorie Charges fixes ».
2. Hermes crée la catégorie et **rédige la description d'après l'historique** (écriture directe).
3. Il propose de reclasser les opérations récurrentes concernées. Au-dessus de 10 lignes, validation.

## 6. API de lecture de l'appli

Routes servies par le relais sous `/api/budget/*`, protégées par un **jeton budget dédié** qui n'ouvre que ces routes et se révoque seul (ni mémoire, ni contrôle mobile).

- `GET /summary?month=2026-11&scope=all|checking|savings` : solde, revenus, dépenses, net, répartition par catégorie, 4 dernières opérations, nombre d'opérations du mois. La répartition ne liste que les catégories du haut : un groupe additionne ses catégories et les détaille dans `children` (ses dépenses directes y figurent sous son propre nom) ; `children` est vide pour une catégorie simple.
- `GET /forecast?days=30` : série du solde jour par jour, solde au dernier jour, point bas (date, montant), alerte de découvert, prochaines opérations récurrentes, objectifs.
- `GET /transactions?month=&scope=&category=&uncategorized=&status=` (`uncategorized=true` : opérations sans catégorie)
- `POST /transactions/:id/category` (corps `{"category_id": ...}` seul, sinon `INVALID_ARGUMENTS`) : classe une opération, statut `ok`, indice de vérification effacé.
- `POST /transactions/:id/internal-transfer` : marque un virement entre comptes du foyer (`kind = internal_transfer`, catégorie retirée, statut `ok`). Il sort de Non classé : `uncategorized=true` ne liste que les opérations `normal`.
- `GET /categories` et `PATCH /categories/:id` (config, exception à la lecture seule). Une modification crée une entrée `change_log` avec `actor = user`.
- `POST /categories`, `POST /categories/merge` : mêmes règles de validation que côté agent si plus de 10 opérations.
- `POST /confirmations/:id` : exécute une écriture gelée (demandée par Mario ou par l'appli), une fois, dans les 30 minutes. `POST /undo/:change_group_id` : annule un groupe (`undone_by = user`).
- `GET /pending` : écritures en attente de validation (impact gelé, question, auteur, expiration) ; `POST /pending/:id/reject` les ferme sans rien écrire.
- `GET /changes?since=` : groupes de modifications récents (auteur, date, annulé ou non, lignes par entité et opération, effet net sur les montants) ; l'appli en tire les reçus avec Annuler.
- `GET /reviews?limit=` (1 à 50, 12 par défaut) : bilans de Mario, du plus récent au plus ancien, complets ; `GET /reviews/:id` : un bilan (`BUDGET_NOT_FOUND` sinon).
- `POST /app-token` : réservé au jeton admin du relais ; délivre le jeton budget de l'appli et révoque le précédent. Seule son empreinte SHA-256 est stockée dans `budget.db`.
- Erreurs : corps `{"error_code", "message", ...}` ; `INVALID_ARGUMENTS` 400, `BUDGET_NOT_FOUND` 404, `BUDGET_VALIDATION_REQUIRED` et `BUDGET_UNDO_REFUSED` 409 (le 409 de validation porte `confirmation_id` et `impact`).
- Chat : canal existant du profil Hermes.

### Règles de calcul

- Les virements internes (`kind = internal_transfer`) sont **exclus** des revenus et des dépenses dans la vue Tous. Dans Courant, afficher « Virements internes exclus : X € vers Épargne ».
- **Solde Tous** = somme des soldes des comptes.
- **Vue Épargne** : versements, retraits et intérêts du mois, courbe du solde en fin de mois sur 6 mois, objectifs liés. Pas de répartition par catégorie. Versement = virement interne entrant ; retrait = tout montant sortant ; intérêt = toute autre entrée.
- **Prévision 30 jours** : solde du jour + récurrences connues + dépense variable estimée (moyenne quotidienne des dépenses non récurrentes sur les 3 derniers mois, 24 €/jour dans la maquette). Le point bas est le minimum de la série. Alerte si le minimum est négatif. Précisions (implémentées) : comptes courants par défaut (`scope`), opérations déjà saisies à une date future comptées ce jour-là, `day_of_month` au-delà de la fin du mois ramené au dernier jour, une dépense est « récurrente » si son libellé contient celui d'une récurrence active, moyenne sur les jours réellement couverts quand l'historique fait moins de 90 jours, point bas = premier jour du minimum. Route `GET /forecast?days=&scope=` (1 à 366 jours) ; outil `budget_get_forecast` pour Mario.
- Arrondi d'affichage des montants de catégories à l'euro, détail à 2 décimales ailleurs.

## 7. Écrans

Tous en 390 × 844, navigation basse à 3 onglets : Aperçu, À venir, Agent.

1. **Aperçu (Tous)** : navigation par mois, solde total, filtre Tous / Courant / Épargne (liens), revenus / dépenses / net, anneau et légende des catégories, lien « Gérer › », 3 dernières opérations dont une « À vérifier ».
2. **Aperçu · Courant** : même structure, solde du compte courant, ligne des virements internes exclus.
3. **Aperçu · Épargne** : solde d'épargne, versements / retraits / intérêts, courbe 6 mois, 2 objectifs avec barres de progression, 2 opérations.
4. **À venir** : solde prévu au 31, mention « Aucun découvert prévu », courbe 30 jours avec point bas et salaire, 4 prochaines opérations, objectif en cours.
5. **Agent** : saisie par message, photo de ticket, question de doute avec réponses rapides, reçus avec Annuler, composer avec joindre et envoyer.
6. **Catégories** : une catégorie en édition (nom, budget, description, couleur, Enregistrer), les autres en liste, boutons Fusionner et Nouvelle catégorie.
7. **Agent · Fusion** : demande de validation avec impact chiffré, puis reçu.
8. **Agent · Création** : création directe, description rédigée, proposition de reclassement avec validation.

La navigation entre écrans est cliquable en mode Play du canvas.

## 8. Design

- Police : **IBM Plex Sans** 400 / 500 / 600, chiffres en `tabular-nums`. Titre de page 20, chiffre principal 38, corps 15, secondaire 12–13.
- Couleurs : texte `#15191F`, texte secondaire `#5A6472`, fond `#F3F4F6`, surface `#FFFFFF`, filet `#DDE1E6`, accent `#0E6B68`, positif `#1D7447`, négatif `#B3321F`, alerte `#A15C00` (texte `#7A4A00` sur `#FFF1D6`).
- Catégories (6 couleurs) : `#0E6B68`, `#2F5FA7`, `#B8741A`, `#7A5AA6`, `#5F6B78`, `#98A2AD`. Toujours accompagnées du nom et du montant.
- Rayons : cartes 12, boutons 10, pastilles 999. Cibles tactiles ≥ 44 px. Pas de mode sombre dans cette version.
- Signe explicite sur les montants (+ / −), pas seulement la couleur.

## 9. Plan de développement proposé

1. **Données et historique** : schéma, `change_log`, annulation, exports de test.
2. **Outils d'écriture d'Hermes** (MCP « budget ») avec règles d'autonomie et reçus.
3. **Entrées** : message, photo de ticket, import CSV / PDF, statut « à vérifier ».
4. **API de lecture** : `/summary`, `/transactions`, `/categories`.
5. **Écrans Aperçu** (3 vues) et **Catégories**.
6. **Prévision** : `/forecast` et écran À venir.
7. **Chat dans l'appli** : reçus, boutons de validation, réponses rapides.

## 10. Décisions (validées le 2026-12-01)

1. **Autonomie d'Hermes** : écriture directe annulable ; validation dans le chat pour toute suppression, toute fusion et tout lot de plus de **10 lignes**.
2. **Entrée des données** : message, photo de ticket, import de relevé **CSV et PDF** en v1, sans synchro bancaire.
3. **Où vivent les données** : relais `mobile-relay`, base séparée `budget.db`, API `/api/budget/*` avec jeton budget dédié. Chat : login WebUI existant, profil Hermes `mario` (déjà en place, mémoire zone `finance`). Outils d'écriture : MCP du relais, profil déduit du jeton.
4. **Forme de l'appli** : **APK séparé** (`:budget`), module commun `:hermes-core` partagé avec l'app Hermes. Pas de sélecteur de profil : l'app ne parle qu'au profil `mario`.
5. **Descriptions de catégories** : rédigées par Mario d'après l'historique, modifiables par Yoann (appli ou chat).
6. **Rétention de l'historique d'annulation** (`change_log`) : **90 jours**. Purgé par le relais au démarrage puis à chaque passage de purge (`MOBILE_RELAY_PURGE_INTERVAL_SECONDS`, 1 h par défaut) ; un fichier budget inaccessible est journalisé (`budget_purge_failed`) sans empêcher le relais de démarrer.
7. **Usage** : Yoann, seul utilisateur. L'app Budget devient le point d'entrée de Mario ; Telegram est l'ancien canal et sera retiré (gateway et `SOUL.md` de Mario à mettre à jour sur le VPS, avec accord).
