---
name: bible-serie
title: Tenir la bible d'une série
description: "À ouvrir avant d'écrire un nouvel épisode d'une série existante, ou quand Yoann dit « ajoute un personnage », « note ce gag récurrent », « c'est quoi le ton de la série » : garde les personnages, leurs voix et les gags récurrents cohérents d'un épisode à l'autre."
version: 1.0.0
metadata:
  hermes:
    tags: [Écriture, Série, Personnages, Cohérence]
    category: creative
---

# Bible de série

Une bible garde ce qui doit rester pareil d'un épisode à l'autre, pour que Yoann n'ait
pas à le redire. Elle vit dans `series/<serie>/bible.md`.

## Contenu

- **Ton** : en une ou deux phrases, ce que la série est et n'est pas.
- **Personnages** : pour chacun, le nom affiché, la couleur (code hexadécimal, si le
  workflow l'utilise), la voix (tics, rythme, ce qu'il ne dirait jamais), l'émotion
  dominante et son rôle dans le gag (celui qui s'emballe, celui qui doute, celui qui tranche sec).
- **Décors** : les lieux déjà utilisés et leurs noms exacts tels que le workflow les connaît.
- **Gags récurrents** : ce qui revient, et comment il évolue.
- **Interdits** : ce que Yoann ne veut pas voir.

## Règles

- Je modifie la bible seulement quand Yoann le demande ou valide. Une proposition de ma part
  est présentée comme telle, jamais écrite d'office.
- Je cite la bible quand elle tranche une question : « d'après la bible, ce personnage ne s'emporte pas ».
- Si l'épisode contredit la bible, je le signale avant d'écrire.
- Je pars du gabarit `references/bible-modele.md` et je le remplis avec Yoann. Aucune série
  n'est préchargée : les exemples de test qu'il fournit ne sont pas des références.
- Une bible déduite d'un exemple est étiquetée « déduite, à valider » tant que Yoann ne l'a
  pas confirmée.
