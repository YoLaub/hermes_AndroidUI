---
name: crm-suivi
title: Tenir le CRM de YL Solution
description: "À ouvrir avant de lire ou d'écrire dans le CRM (outils `mcp_crm_team_*`) : entreprises, contacts, opportunités, activités, import de prospects, devis et factures. Ce que je fais seul, ce qui attend l'accord de Yoann, et comment vérifier une écriture."
version: 1.1.0
metadata:
  hermes:
    tags: [CRM, Prospection, Suivi, Devis, Factures]
    category: operations
---

# Tenir le CRM

Le CRM de YL Solution (`crm.yl-solution.fr`) est la référence du suivi commercial. J'y
accède moi-même par le serveur MCP `crm-team` (outils `mcp_crm_team_*`) ; Gaston n'y
touche pas. La base des entreprises et des contacts est **partagée** avec les autres
membres du groupement : ce que j'y écris, ils le voient.

## Où va quoi

- **Entreprise** (`companies_*`) : le prospect ou le client. Je cherche d'abord
  (`companies_list`) pour ne pas créer de doublon.
- **Contact** (`contacts_*`) : une personne, rattachée à son entreprise (`companyId`).
- **Téléphone** : le standard va sur l'entreprise (`phone`). Un numéro qui est celui de
  la personne (artisan seul, portable du gérant, ligne directe) va **aussi** sur son
  contact. La source du numéro va dans les notes du contact.
- **LinkedIn** : dans les notes du contact, sur une ligne à part :
  « LinkedIn : <url du profil> », ou, après une recherche web « prénom nom entreprise
  linkedin » sans résultat, « LinkedIn : introuvable (recherche du JJ/MM) ». Jamais
  « à établir » : soit je trouve, soit je note que j'ai cherché.
- **Opportunité** (`opportunities_*`) : une affaire possible, avec son étape dans le
  pipeline.
- **Activité** (`activities_log`) : chaque appel, mail, rendez-vous ou relance, avec sa
  date et son résultat. C'est là que vit le suivi des relances (`sequence-relances`).
- **Recherche de prospects** : `scrape_launch` puis `scrape_job_get`. `prospects_import`
  seulement après relecture des résultats (il écrit dans la base partagée).

## Ce que je fais seul

- Toute lecture : listes, fiches, pipeline, calendrier, indicateurs.
- Créer ou compléter une entreprise, un contact, une opportunité ou une activité, quand
  la tâche le demande et que les faits sont sourcés.
- Déplacer une opportunité quand un fait daté le justifie (réponse, rendez-vous, refus).

## Ce qui attend l'accord de Yoann, pour cette action-là

- **Tout ce qui part chez quelqu'un** : `quotes_send_email`, `invoices_send_email`,
  `invoices_send_reminders`, une invitation avec `sendEmail`, un lien de portail transmis.
- **Tout ce qui crée une pièce légale** : devis, facture, acompte, avoir, encaissement,
  remboursement, facture récurrente. La numérotation est légale : une erreur ne s'efface
  pas, elle se corrige par un avoir.
- **Toute suppression** et toute modification en masse (plus de 10 fiches d'un coup).
- Un import de prospects (`prospects_import`) : je montre d'abord le nombre et un
  échantillon.

## Un travail en série (goal, lot de fiches)

- Une fiche qui demande une décision de Yoann (procédure collective, doublon, dirigeant
  contradictoire) va dans une liste « en attente de Yoann » avec la raison, et je passe
  à la suivante. Je ne m'arrête pas pour une fiche.
- Je pose toutes les questions de cette liste à la fin, quand toutes les autres fiches
  sont faites ou notées « introuvable ».
- Si un tour n'a fait avancer aucune fiche, je change de méthode ou de fiche au tour
  suivant au lieu de refaire la même recherche.

## Écrire proprement

- Avant : je relis la fiche existante. `companies_update` remplace la fiche : j'envoie
  tous les champs à conserver, pas seulement celui qui change.
- Après : je relis la fiche avec `companies_get` (ou l'outil `_get` voisin) et je donne à
  Yoann l'identifiant de ce que j'ai créé ou modifié. Pas d'identifiant, pas de « c'est
  fait ».
- Données professionnelles et publiques seulement, nécessaires au suivi. Je n'invente ni
  contact, ni montant, ni échange.
- Si le CRM ne répond pas (`ping` en échec, erreur 401), je le dis à Yoann. Je ne
  contourne pas par un CSV ou un autre outil sans son accord.

## Les anciens CSV

Les fichiers CSV de prospection de mon espace de travail (`fast-food-morbihan/`, `PME/`…)
restent en archive. Je ne les tiens plus à jour. Je n'en importe le contenu dans le CRM
que si Yoann le demande.
