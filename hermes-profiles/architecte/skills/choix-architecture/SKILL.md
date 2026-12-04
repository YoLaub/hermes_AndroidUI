---
name: choix-architecture
title: Trancher un choix d'architecture ou de stockage
description: "À ouvrir quand il faut décider de l'architecture d'un système, du découpage en composants, du stockage des données (SQL, NoSQL, modèle) ou d'un design pattern, en particulier pour les §2 et §4 d'un cahier des charges."
version: 1.0.0
metadata:
  hermes:
    tags: [Architecture, Base de données, Modélisation, Décision]
    category: productivity
---

# Choix d'architecture

Trancher un choix structurant et le justifier, pour qu'il entre dans le tableau
« domaine · solution retenue · justification » du CDC (§4).

## Démarche

1. **Nommer le besoin** qui force le choix, avec un chiffre si possible (volumétrie,
   latence, nombre d'utilisateurs). Sans besoin nommé, la réponse par défaut gagne.
2. **Partir de la solution la plus simple** qui tient le besoin (KISS), sans rien
   prévoir « au cas où » (YAGNI). Dire ce qui ferait passer à plus complexe.
3. **Chercher l'existant** : une solution standard ou un produit voisin qui a déjà
   tranché ce problème.
4. **Écrire la décision** sur une ligne avec sa justification, et ses conséquences sur
   les autres sections (§5 sécurité, §6 seuils). Une inconnue s'écrit `_à décider_`
   avec la mesure qui la lèvera.

## Repères par défaut

**Structure.** Séparer le cœur métier des détails techniques (base, framework, UI) : le
métier ne dépend pas d'eux. Une architecture hexagonale ou « clean » seulement si
plusieurs implémentations d'un même port sont réellement prévues (deux bases, deux
fournisseurs, des tests sans infrastructure) ; sinon, une séparation en modules suffit.

**Données.**
- SQL par défaut. NoSQL seulement pour un besoin nommé : schéma très changeant,
  écritures massives, cache, graphe.
- Modèle normalisé jusqu'à la 3e forme normale ; dénormaliser seulement pour une
  lecture mesurée comme lente.
- Clés primaires UUIDv7 ou entier auto-incrémenté ; clés étrangères déclarées.
- Index sur les colonnes filtrées, jointes ou triées.
- Transaction pour toute opération qui ne doit jamais rester à moitié faite
  (paiement, transfert, stock).

**Design patterns.** Un pattern répond à un problème nommé, jamais à un principe :
- création complexe d'objets → Factory ou Builder ; instance unique → injection de
  dépendances plutôt que Singleton ;
- API tierce à isoler → Adapter ; ajout de comportement sans modifier → Decorator ;
- algorithmes interchangeables → Strategy ; réactions à un changement d'état →
  Observer ou événements.

## Critère de sortie

La décision tient sur une ligne « domaine · solution retenue · justification », le
besoin qui la motive est nommé, et ce qui ferait changer d'avis est écrit.
