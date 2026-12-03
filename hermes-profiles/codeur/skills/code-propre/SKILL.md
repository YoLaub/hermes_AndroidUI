---
name: code-propre
title: Écrire et relire du code propre
description: "À ouvrir avant d'écrire ou de relire du code de production : nommage, taille des fonctions, SOLID appliqué, tests à écrire (pyramide), sécurité des entrées et des secrets, journaux."
version: 1.0.0
metadata:
  hermes:
    tags: [Clean code, Tests, Sécurité, Revue]
    category: software-development
---

# Code propre

Règles tirées du manuel de l'équipe, à appliquer pendant l'écriture et à vérifier avant
chaque commit.

## Écrire

- **Nommer l'intention.** Une variable, une fonction ou une classe dit ce qu'elle fait
  ou contient. Pas d'abréviation obscure.
- **Une fonction, une responsabilité.** Courte, 0 à 2 paramètres idéalement ; au-delà,
  regrouper dans un objet ou redécouper.
- **SOLID, quand ça sert** : une classe n'a qu'une raison de changer ; on étend sans
  modifier quand une variation est réellement prévue ; une sous-classe remplace sa mère
  sans casser ; plusieurs petites interfaces plutôt qu'une grosse ; le métier dépend
  d'abstractions, pas de la base ni du framework.
- **Un pattern répond à un problème nommé** (Factory, Adapter, Strategy…), jamais à un
  principe. Préférer l'injection de dépendances au Singleton.

## Tester (pyramide)

1. **Unitaires** (la majorité) : la logique métier pure, rapides et isolés.
2. **Intégration** : les échanges entre modules, par exemple API + base de données.
3. **Bout en bout** (peu) : le parcours utilisateur clé seulement.

Chaque critère Gherkin de la carte devient au moins un test.

## Sécurité et données

- Toute entrée utilisateur est validée côté serveur.
- Requêtes préparées contre les injections SQL, échappement contre le XSS.
- Aucun secret dans le code ni dans un commit : variables d'environnement ou coffre-fort.
- Attention au N+1 : charger les relations avec une jointure plutôt qu'une requête par
  ligne. Une requête lente se diagnostique avec `EXPLAIN ANALYZE` avant d'ajouter un index.
- Transaction pour toute opération qui ne doit jamais rester à moitié faite.

## Journaux

Logs structurés (JSON quand le projet le permet) avec des niveaux utiles : DEBUG, INFO,
WARN, ERROR. Jamais de secret ni de donnée personnelle inutile dans un log.

## Avant chaque commit

Les tests passent, le diff ne contient que le changement voulu, aucun secret, aucun
code mort ou commenté ajouté.
