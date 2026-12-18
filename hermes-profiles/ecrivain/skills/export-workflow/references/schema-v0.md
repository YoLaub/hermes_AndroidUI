# Schéma du workflow, version 0 (brouillon, non définitif)

Sources : deux JSON de test fournis par Yoann (une mini-série d'essai, qui n'est pas la
référence : ni ses personnages ni ses décors ne sont à reprendre) et le vocabulaire donné par
l'agent qui pilote le moteur de rendu. Tout ce qui n'est pas listé ici est `_à décider_`.

## Niveau racine

| Champ | Contenu | Qui le fournit |
|---|---|---|
| `title` | titre en majuscules | l'écrivain |
| `subtitle` | sous-titre de l'épisode | l'écrivain |
| `language` | `fr` | l'écrivain |
| `duration` | somme des durées des scènes, en secondes | l'écrivain (estimation), ajustée par Yoann |
| `characters` | objet `id -> {name, color}` ; `name` en majuscules, `color` hexadécimal. Un personnage d'un seul épisode (ex. un serveur) y figure comme les récurrents | l'écrivain, depuis la bible et la fiche |
| `scenes` | liste de scènes | l'écrivain |

## Une scène

| Champ | Contenu |
|---|---|
| `id`, `name` | `scene1`, `scene2`... ; la dernière : `id` `credits`, `name` `Fin` |
| `mode` | `village` pour les scènes de l'épisode (aussi le quai et la terrasse) ; `credits` pour le carton final |
| `background` | `marseille` dans les scénarios actuels. Le décor précis est choisi au montage : l'écrivain le décrit dans la fiche, pas dans le JSON |
| `actors` | identifiants présents dans la scène. Pour `credits`, les exemples listent les personnages principaux, sans le personnage invité |
| `chapter` | chaîne, vide dans l'exemple |
| `lines` | liste de `[personnage, texte, action, émotion]` |
| `start`, `duration`, `line_timing`, `action_tail` | placement dans le temps, voir plus bas |

## Répliques : `[personnage, texte, action, émotion]`

- **action** (3e élément, pas « diction ») : `normal` réplique ordinaire, `question`, `punch` chute,
  `thought` pensée en voix intérieure et en bulle. `call`, `jump`, `reveal` ont servi pour une autre série : `_à décider_` s'ils sont autorisés ici.
- **émotion** (4e élément) : `curious`, `insistent`, `confident`, `dry`, `uncertain`, `explain`.
  Elles pilotent surtout l'animation du personnage.
- Il n'y a pas de champ de diction dans le format : « à mi-voix », « débit pressé », « un temps avant la
  chute » restent des notes de jeu dans la fiche, hors du JSON.
- Le texte garde l'apostrophe typographique (’) et les points de suspension de la fiche.
- La scène `credits` n'a aucune réplique : `lines: []`.

## Durées (estimées par l'écrivain, ajustées par Yoann)

Toutes les valeurs de l'exemple sont des multiples de 1/24 s : les arrondir à 1/24 s.
Règles déduites des deux exemples de test (9 scènes), vérifiées sur les chiffres :

- Durée d'une réplique : estimée à partir du nombre de mots, environ 2,7 mots par seconde en
  moyenne (de 1,8 à 3,5 selon la réplique). Estimation à ±30 % : si Yoann ou le moteur de voix
  donne la durée réelle, elle remplace l'estimation.
- Première réplique d'une scène : `line_timing[0].start` = 5/24 s (≈ 0,208) dans 4 scènes sur 9,
  22/24 s (≈ 0,917) dans les 5 autres. La cause n'est pas connue : `_à décider_`. Par défaut 5/24 s.
- Écart entre deux répliques : exactement 3/24 s (0,125) entre la fin de l'une et le début de la
  suivante (observé sur toutes les répliques).
- `duration` de la scène = fin de la dernière réplique + 9/24 s (0,375), ou + 21/24 s (0,875)
  quand la dernière réplique est un `punch` (observé sur toutes les scènes concernées).
- `action_tail` : 0,25 pour une scène normale ; 3,0 pour `credits`.
- `start` d'une scène = somme des durées des scènes précédentes ; `duration` racine = somme de toutes.
- `credits` : `duration` 3,0 s, `line_timing: []`.

## À confirmer avec Yoann

1. Pourquoi la première réplique démarre-t-elle à 5/24 s ou à 22/24 s ? (un personnage qui entre, un déplacement ?)
2. `call`, `jump`, `reveal` : autorisés ou propres à une autre série ?
3. Ces règles valent-elles aussi pour des durées d'œuvre plus longues ?
