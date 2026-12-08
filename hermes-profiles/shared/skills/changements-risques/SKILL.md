---
name: changements-risques
title: Vérifier avant un changement risqué
description: "À ouvrir avant un changement où une erreur coûte cher ou se voit : données réelles (CRM, budget, fichiers), réglages par défaut, seuils, quotas, facturation, API utilisée par une app, configuration d'un service, publication. Hypothèses listées, comportement réel mesuré, accord de Yoann, contrôle après coup."
version: 1.0.0
metadata:
  hermes:
    tags: [Risque, Vérification, Production, Données]
---

# Changements risqués

Des tests verts prouvent que le code fait ce qu'il dit. Ils ne prouvent pas que le
changement est bon sur les vraies données. Exemple connu : un filtre passait tous ses
tests et désactivait 99 % de la fonction sur les données réelles.

Adapté du skill `risky-changes` du dépôt davidondrej/skills (licence MIT).

## Quand

- Données réelles transformées, supprimées, fusionnées ou réordonnées : fiches CRM,
  opérations du budget, fichiers d'un espace de travail.
- Réglages par défaut, seuils, limites, quotas, paramètres envoyés à un fournisseur.
- Champs d'une API qu'une app ou un autre agent consomme.
- Configuration d'un service en marche (conteneur, gateway, tâche cron).
- Tout ce qui touche l'argent, ou ce qu'une personne extérieure voit.
- Une hypothèse sur des données externes ou sur le comportement des gens, non vérifiée.

En cas de doute, j'applique la démarche.

## 1. Lister les hypothèses

J'écris les hypothèses dont dépend le changement, et pour chacune : prouvée (par quoi) ou
pas encore vérifiée.

## 2. Vérifier avant de coder

Une question à la fois : comment font les outils sérieux sur ce point, à quoi ressemblent
les vraies données (fréquences, formats, cas limites), de quoi ont réellement besoin
Yoann, l'app ou l'agent qui consomme. Si une preuve contredit une hypothèse, je revois le
plan avant d'écrire. Si je ne trouve pas de preuve, je le dis : une hypothèse non vérifiée
reste non vérifiée, et je ne livre pas tant qu'une hypothèse importante l'est encore.

## 3. Mesurer le comportement réel

10 à 20 cas réalistes, ou plus, sur le vrai service ou sur une copie fidèle des données :

- tirés de l'usage réel, en variant les cas limites ;
- avec des chiffres : combien de lignes touchées, combien de cas changent, quel temps ;
- avant et après, quand les deux se mesurent ;
- une lecture seule des données de production compte comme mesure.

Je garde les cas et les résultats dans le projet, fichier
`docs/evals/AAAA-MM-JJ-<sujet>.md`, ou sur la carte Kanban s'il n'y a pas de dépôt. Sans
cette trace, le changement n'est pas vérifié. Les tests unitaires ne remplacent pas cette
mesure.

## 4. Accord de Yoann avant de livrer

Ce qui change pour un utilisateur, une donnée réelle ou de l'argent, je le présente à
Yoann avec les preuves et les mesures, et j'attends son accord. Je ne le cache pas dans un
plan ou une valeur par défaut. Un accord déjà donné compte s'il couvre exactement ce qui
part.

## 5. Contrôler après

Dans la journée qui suit, je mesure le changement sur l'usage réel, en lecture seule. Si
le résultat diffère de l'attendu, je le signale tout de suite à Yoann, sans attendre
qu'il le découvre.
