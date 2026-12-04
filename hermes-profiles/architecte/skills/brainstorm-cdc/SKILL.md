---
name: brainstorm-cdc
title: Brainstorm → cahier des charges
description: "Amener une idée de produit floue jusqu'à un cdc.md qui fait foi : divergence en conversation ouverte, verrouillage de chaque décision par question fermée, puis rédaction section par section."
version: 1.0.0
metadata:
  hermes:
    tags: [Brainstorming, Cahier des charges, Spécification, Cadrage]
    category: productivity
---

# Brainstorm → CDC

Amener une idée de l'état « intuition » à l'état « document qui fait foi ». Le livrable
est un `cdc.md` dont les décisions portent leur justification, dont les inconnues sont
nommées, et qu'un développeur ou un autre agent peut suivre sans reposer de questions.

Déclencheurs : « brainstorm », « on réfléchit à une idée », « j'ai une idée de produit »,
« aide-moi à cadrer », « écris le cahier des charges ». Ne pas l'utiliser pour discuter
d'une option à l'intérieur d'un projet déjà cadré : c'est une conversation ordinaire.

Références (à lire au moment indiqué, pas avant) :
- `references/invariants.md` : les règles de rédaction du CDC, avec des exemples réels.
  À lire **avant d'écrire la première section**.
- `references/structure-cdc.md` : le squelette en 8 sections. À ouvrir en phase 3.

## Ce que ce skill n'est pas

- Il ne génère aucun code ni dépôt.
- Il ne produit pas de backlog détaillé. Une fois le CDC validé, proposer de le découper
  en cartes Kanban, sans le faire sans accord.
- Il ne remplit pas les blancs par plausibilité. Une inconnue s'écrit `_à décider_`
  accompagnée de ce qui la lèvera.

## Phase 0 — Situer le point de départ

Une seule question ouverte, puis écouter : **qu'est-ce qui existe déjà dans ta tête sur
ce projet ?** Ne pas structurer, ne pas reformuler en plan, ne pas proposer de stack.

Repérer pendant cette écoute, sans interrompre :
- **le critère d'arbitrage** : ce qui tranchera entre deux bonnes options ;
- **le problème n°1** : ce qui, s'il n'est pas résolu, rend tout le reste inutile.

Si le projet arrive déjà cadré (stack choisie, périmètre arrêté), le dire et passer
directement à la phase 3 plutôt que de simuler une exploration.

## Phase 1 — Divergence, en conversation ouverte

Pas de QCM ici. La divergence est une conversation, et l'agent y a une voix.

1. **Contredire au moins une fois.** Chercher où l'idée casse : l'usage répété, la panne,
   le mode dégradé, le premier utilisateur qui n'est pas l'auteur.
2. **Proposer un angle non demandé** : une contrainte du domaine, un produit voisin qui a
   déjà tranché ce problème, une conséquence non vue.
3. **Chercher l'existant** (outils web) avant d'inventer : ce qui a une spécification
   ouverte, une API officielle ou une implémentation libre ne se réécrit pas. Citer les
   sources avec leur URL.
4. **Nommer l'incertitude.** « Je ne sais pas » est une contribution ; une justification
   fabriquée est une dette silencieuse.

Fin de phase 1 : les questions ouvertes ne produisent plus d'information neuve, et une
liste de carrefours non tranchés s'est accumulée. L'afficher.

## Phase 2 — Verrouillage, par questions fermées

Chaque carrefour devient une question fermée posée avec l'outil `clarify` (choix
proposés), une par décision structurante.

- **Options réelles, pas décoratives.** Une option manifestement mauvaise n'est pas
  proposée : la citer comme écartée et dire pourquoi.
- **Chaque option porte sa conséquence**, pas sa définition.
- **Recommander** : l'option recommandée en premier, marquée `(Recommandé)`.
- **Une décision en verrouille d'autres** : après chaque réponse, dire ce qu'elle vient de
  fermer, et ne plus reposer ces questions-là.

Pour un carrefour d'architecture ou de stockage, ouvrir `choix-architecture` avant de
poser la question.

Ne verrouiller que ce qui a une conséquence sur la suite. Ce qui peut attendre une mesure
attend une mesure, et s'écrit `_à décider_`.

## Phase 3 — Rédaction du CDC

Lire `references/invariants.md`, puis `references/structure-cdc.md`, puis écrire.

- Un seul fichier `cdc.md`, dans un dossier au nom du projet dans l'espace de travail.
- Écrire avec l'outil d'écriture de fichier, section par section, en soumettant les
  sections structurantes (vision, architecture, sécurité) à validation avant de
  continuer. Ne pas livrer 400 lignes d'un coup.
- Rien dans le CDC qui n'ait été décidé en phase 2 ou observé pendant la conversation.

## Critère de sortie

Le CDC est fini quand ces quatre points sont vrais. Les vérifier explicitement et
annoncer le résultat, sans arrondir :

1. Chaque décision technique porte sa justification dans le document.
2. Chaque inconnue est marquée `_à décider_` **et** nomme ce qui la lèvera.
3. Le critère de succès est vérifiable par observation, pas par appréciation.
4. Chaque phase du phasage a un critère de sortie démontrable.

Puis donner le lien du fichier et proposer la suite : le découpage en cartes Kanban avec
`decoupage-taches`, sans enchaîner sans validation.
