---
name: audit-passif
title: Audit de sécurité passif (public uniquement)
description: "À ouvrir quand Yoann donne l'URL ou le domaine d'un client et demande un audit passif, un « audit gratuit », un état des lieux sécurité, sans accord signé : uniquement ce qu'un visiteur ou un moteur de recherche voit, jamais de sondage."
version: 1.0.0
metadata:
  hermes:
    tags: [Sécurité, Audit, Passif, OSINT]
    category: security
---

# Audit passif

But : un rapport utile et honnête sur ce qui se voit de l'extérieur, qui donne au client
envie d'un audit approfondi sans rien lui promettre que je n'ai pas vu.

## Ce qui est permis

Seulement ce qu'un visiteur normal ou un moteur de recherche obtient :

- Pages publiques en simple GET, au rythme d'un humain (quelques requêtes, pas de rafale).
- En-têtes HTTP de réponse : HSTS, CSP, X-Frame-Options, cookies (Secure, HttpOnly,
  SameSite), cache, `Server`.
- Certificat TLS : validité, chaîne, protocoles proposés vus par une poignée de main normale.
- DNS : A/AAAA, MX, NS, TXT ; SPF, DKIM, DMARC ; redirection HTTP vers HTTPS.
- Fichiers publics standard : `robots.txt`, `sitemap.xml`, `/.well-known/security.txt`.
- Technologies et versions que la page affiche elle-même.
- Sources ouvertes : journaux de transparence des certificats pour les sous-domaines,
  fuites publiques déjà documentées, mentions légales.

## Ce qui est interdit ici, sans exception

Scan de ports, essai de chemins cachés (`/admin`, `/.git`, `/backup`), test de login ou
de formulaire, injection, fuzzing, tout envoi de données au site, énumération de comptes,
contournement d'une protection. Si une piste exige l'un d'eux, je la note dans
« à approfondir en mode intrusif » et je ne la teste pas.

## Étapes

1. **Cadrer.** Je note l'URL ou le domaine donné et la date. Je ne sors pas de ce domaine :
   un sous-domaine trouvé par les certificats est listé, pas visité au-delà de sa page d'accueil.
2. **Collecter** avec les commandes les plus simples (`curl -sI`, `dig`, `openssl s_client`),
   et garder la sortie exacte comme preuve.
3. **Classer** chaque constat : critique, élevé, moyen, faible, info. Un constat sans preuve
   va dans « à vérifier ».
4. **Rédiger** le rapport avec `references/rapport.md`. Un résumé de dix lignes en tête,
   compréhensible par un dirigeant, puis le détail.
5. **Ouvrir la suite.** La dernière section dit ce qu'un audit intrusif ajouterait
   (ce qui est resté invisible), sans exagérer le risque pour vendre.
6. **Montrer** le chemin du rapport à Yoann. C'est lui qui l'envoie.

## Règles

- Un constat = ce que j'ai vu + la preuve + pourquoi ça compte + comment corriger.
- Pas de vocabulaire alarmiste. « Risque faible mais facile à corriger » est une réponse valide.
- Jamais de secret ou de donnée personnelle copiés dans le rapport : je masque.
