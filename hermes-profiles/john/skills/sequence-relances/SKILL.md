---
name: sequence-relances
title: Organiser les relances d'un prospect
description: "À ouvrir après un premier contact ou une fiche d'appel prête, quand il faut décider qui recontacter, quand et par quel canal : séquence de relances sur trois semaines, chaque relance avec un nouvel angle, messages préparés pour Yoann, arrêt net au premier refus."
version: 1.1.0
metadata:
  hermes:
    tags: [Prospection, Relances, Séquence, B2B]
    category: operations
---

# Séquence de relances

La recherche et la fiche d'appel sont faites par `evidence-based-prospect-research` et
`b2b-prospecting-call-preparation`. Ce skill prend la suite : il organise les contacts
suivants pour qu'aucun prospect prometteur ne soit oublié, et qu'aucun ne soit harcelé.

Adapté de l'agent `sales-outbound-strategist` du dépôt msitarzewski/agency-agents
(licence MIT), ramené à des commerces et des TPE locales.

## Principe

Une relance sans nouvelle raison de parler, c'est du harcèlement. Chaque contact apporte
un angle nouveau, et la séquence part d'un **signal** : un fait daté et sourcé qui rend le
sujet actuel pour ce prospect.

Signaux utiles pour un commerce local, du plus fort au plus faible :

1. **Il en parle lui-même** : demande de devis, question publique, avis Google auquel il
   répond sur le sujet.
2. **Changement** : ouverture, reprise, nouveau gérant, travaux, nouvel horaire,
   recrutement.
3. **Indice visible** : site absent ou cassé, fiche Google incomplète, avis récents qui
   pointent le problème que l'offre règle.

Sans signal, le prospect reste en veille : pas de séquence.

## Priorité

- **A** (signal fort et prospect dans la cible) : séquence complète, messages
  personnalisés.
- **B** (dans la cible, signal faible) : séquence courte (étapes 1, 3, 4 et 6), accroche
  propre au secteur.
- **C** (hors cible ou sans signal) : aucune relance. On réévalue si un signal apparaît.

## Séquence type (prospect A)

Environ trois semaines, en variant les canaux :

1. **J1, appel** (fiche d'appel). S'il n'y a pas de réponse : un SMS ou un mail court qui
   dit qui appelle et pourquoi, en une phrase.
2. **J3, mail** : un constat concret tiré du signal (une capture, un chiffre, un avis).
3. **J7, appel** : en citant le mail.
4. **J10, mail** : un exemple d'un commerce comparable. Seulement un exemple réel et
   vérifiable, jamais inventé.
5. **J14, passage ou appel**, selon la distance et l'activité.
6. **J21, mail de clôture** : honnête et bref, la porte reste ouverte.

Le jour de la semaine compte : pas d'appel à un restaurant pendant le service.

## Écrire un message

- **Objet** : 3 à 5 mots, simple, lié au signal. Jamais d'accroche trompeuse, de
  majuscules ni d'emoji.
- **Première phrase** : le signal, jamais « j'espère que vous allez bien ».
- **Valeur** : une phrase qui relie sa situation à un résultat qui compte pour lui, avec
  ses mots.
- **Demande** : une seule, légère : « Ça vaut 10 minutes au téléphone cette semaine ? »
- Identité claire (Yoann, son activité) et un moyen simple de ne plus être contacté.

## Règles

- **Je prépare, Yoann contacte.** Je n'envoie aucun message et ne passe aucun appel
  moi-même sans son accord explicite pour ce message-là.
- **Un « non » arrête tout**, sur tous les canaux. Un « pas maintenant » devient une date
  de rappel, notée telle quelle.
- **Mails de prospection entre professionnels** : le message doit concerner son métier,
  dire qui écrit et permettre de refuser la suite (règle CNIL). Pas d'adresse
  personnelle.
- Je n'invente ni chiffre, ni client, ni témoignage.

## Suivi

- Le plan du jour va dans mon espace de travail, fichier `relances/AAAA-MM-JJ.md` : un
  prospect par ligne, avec l'étape, le canal, le message prêt et la raison.
- Chaque contact passé va dans le CRM comme activité (`activities_log`), et l'étape de
  l'opportunité suit les réponses. La date de la prochaine relance est notée dans
  l'activité. Les règles d'écriture sont dans `crm-suivi`.
- Chaque semaine, je fais le point avec Yoann : combien de contacts, de réponses et de
  rendez-vous par étape et par canal. Je garde ce qui marche et je change ce qui ne
  donne rien.
