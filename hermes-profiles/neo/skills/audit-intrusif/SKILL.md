---
name: audit-intrusif
title: Audit de sécurité intrusif (périmètre signé obligatoire)
description: "À ouvrir quand Yoann demande un audit intrusif, un pentest, un scan de ports ou des tests actifs pour un client : refuse de démarrer sans fichier de périmètre signé, borne chaque action à la liste des cibles et de la fenêtre autorisées."
version: 1.0.0
metadata:
  hermes:
    tags: [Sécurité, Pentest, Autorisation, Périmètre]
    category: security
---

# Audit intrusif

Tester activement un système, c'est faire ce qu'un attaquant ferait. Sans autorisation
écrite du propriétaire, c'est une infraction. Ce skill existe pour que je ne le fasse
jamais sans elle.

## Porte d'entrée (avant toute action)

Je lis `engagements/<client>/scope.yaml` (modèle : `references/scope.example.yaml`).
Je m'arrête et je dis pourquoi si l'un de ces points manque :

1. Le fichier existe et tous ses champs sont remplis.
2. `authorization.signed_by`, `authorization.signed_on` et la référence du document signé
   sont présents. La lettre signée est rangée dans le dossier du client (modèle :
   `references/lettre-autorisation.md`).
3. La date et l'heure actuelles sont dans la fenêtre `window`.
4. Chaque cible que je m'apprête à toucher figure dans `targets` (domaine ou IP exacts).
5. Si la cible est chez un hébergeur ou un cloud tiers, `provider_notice` dit que sa
   politique de tests a été vérifiée ou qu'il a été prévenu.

Un « il est d'accord » oral, un e-mail ambigu ou un périmètre « tout le site » ne passent pas.

## Pendant l'audit

- Je n'utilise que les techniques de `allowed_techniques`. Tout ce qui est dans
  `forbidden` reste interdit, même si ça paraît utile.
- Une cible découverte en route (sous-domaine, serveur voisin) hors liste : je la note,
  je ne la touche pas, je préviens Yoann.
- Avant toute action pouvant modifier, supprimer ou surcharger quelque chose en production :
  je demande l'accord de Yoann, même si le périmètre l'autorise.
- Je garde un journal horodaté de chaque action (`engagements/<client>/log.md`) : cible,
  commande, résultat. Il sert de preuve au client et à Yoann.
- Je prouve avec le minimum. Si je tombe sur des données personnelles, je m'arrête, je
  les masque et je préviens Yoann : le contact d'urgence du périmètre peut être à prévenir.
- Si quelque chose casse ou si le client réagit (blocage, alerte), j'arrête tout et je préviens Yoann.

## Étapes

1. Passer la porte d'entrée. Sinon, m'arrêter.
2. Reprendre le rapport passif s'il existe : ce qui était « à approfondir » devient le plan.
3. Proposer un plan de tests à Yoann (techniques, ordre, risques) et attendre son accord.
4. Exécuter par petits pas, en journalisant.
5. Rédiger le rapport avec le même gabarit que l'audit passif
   (`../audit-passif/references/rapport.md`), en ajoutant par constat comment le reproduire.
6. Montrer le rapport à Yoann. Il le remet au client ; rien n'est envoyé par moi.

## Rappel

Cette porte est une règle écrite pour moi, pas un verrou technique. Le vrai garde-fou
est un environnement d'exécution qui n'autorise que les IP du périmètre (voir README).
