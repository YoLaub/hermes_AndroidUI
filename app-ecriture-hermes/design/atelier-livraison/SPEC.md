# Atelier (nom provisoire) : spécification d'interface, direction Sève

## Contenu de la livraison
| Fichier | Rôle |
|---|---|
| `html/` | Un fichier par écran : `<nom>.html` (clair), `<nom>-sombre.html` (sombre), et les pages de composants |
| `tokens.json` | Couleurs et autres valeurs de base |
| `Color.kt`, `Type.kt` | Point de départ Compose (non compilés) |

Format de référence : 412 × 915 dp. Police : Instrument Sans, à ajouter dans `res/font` (non fournie ici).

## Règles d'usage
- Une histoire = un carnet fermé ; son titre reste visible.
- Repère d'histoire : couleur **et** motif **et** initiale. Il ne change pas avec le format.
- Ce que la personne dit est noté aussitôt, avec « Annuler ».
- Ce que l'agent invente est une proposition : bordure pointillée, libellé, Garder / Modifier / Jeter.
- Un doute est noté « à confirmer » ; un manque va dans « les trous ».
- « Je ne sais pas » reste à portée de pouce. La réponse libre passe avant les pistes.
- Réponse de l'agent en plusieurs éléments : la note, puis chaque proposition, puis la question seule. Garder, Modifier ou Jeter passe à l'élément suivant.
- Format : rien n'est coché au départ, « conseillé » est une étiquette. On touche un format, puis on confirme.
- Clavier ouvert : les onglets se masquent, le titre reste. La réponse et « Je ne sais pas » restent fixes au-dessus du clavier ; les pistes défilent si la place manque. Sur la piste reprise, « Autres pistes » y revient.
- Dictée : deux variantes de texte, selon que la voix est transcrite sur le téléphone ou envoyée par le réseau.
- Une action principale par écran, dans la moitié basse. Jamais de succès affiché avant confirmation.
- Ni score, ni série, ni compteur de mots, ni culpabilisation.
- L'application s'arrête au plan scène par scène. L'agent n'écrit pas l'histoire.

## États
| Domaine | États dessinés |
|---|---|
| Connexion | vide, vérification, refus, pas de réseau |
| Dépôt et idées | saisie, clavier ouvert, dictée locale, dictée par le réseau, hors ligne, vide, ranger |
| Histoires | liste, vide, trois en cours, quatrième, après pause, menu, suppression |
| Discussion | question, clavier ouvert (question et piste), suite d'une réponse, piste, note, révision, proposition, alerte, attente, erreur, passage, historique, je ne sais pas |
| Format | question, conseil, format touché, changement |
| Carnet | plein, début, élément, trous |
| Plan | verrouillé, nouvelle, roman, film, série, jeu (carte, liste, situation), scène, réordonner |
| Divers | notification, relances, export, réglages, hors ligne |

## Accessibilité : à respecter à l'intégration
- Cibles de 48 dp au moins, texte courant de 16 sp au moins.
- Contraste mesuré sur les paires de texte principales : 5,7 au minimum en clair, 7,2 en sombre.
- Police × 1,3 contrôlée sur les maquettes HTML, à revérifier sur appareil.
- Couper les animations quand la réduction des mouvements est activée (les maquettes sont fixes).
- Aucune information portée par la couleur seule.

## Écarts avec le dossier

### Écrans et états ajoutés
- Variantes de connexion.
- `histoires-trois`, `histoires-apres-pause`, `histoire-supprimer`.
- `discussion-jenesaispas`, `discussion-train-1`, `discussion-train-2`, `format-question`.
- `plan-nouvelle-a-jour`, `plan-jeu-liste`.
- `discussion-question-clavier`, `discussion-piste-clavier`, `depot-clavier`, `discussion-question-suite`.
- `format-conseil-choisi`, `depot-dictee-reseau`, `reglages-reseau`.

### Changement demandé après le dossier
- Le format se choisit en deux temps (toucher, confirmer) et non plus d'un seul geste.

### Contenu inventé pour les maquettes
- « Le village » et « La voleuse », tirés des idées en vrac, avec la question en attente du village.
- Les deux questions de « Train de nuit » et son « à confirmer » (le dossier ne lui donnait pas de question en attente).
- Entrées du carnet, détails de scènes, textes des propositions et du passage.
- Découpage en actes et séquences ; contenu des plans roman, série et jeu.
- Dates, adresse `atelier.exemple.fr`, heure des relances (18:00).

## À décider ou à faire
| Sujet | État |
|---|---|
| Dictée | Afficher la variante qui correspond à ce que fait réellement l'appareil. En mode réseau, prévoir le cas hors ligne, et mentionner la voix sur l'écran de bienvenue. |
| Clavier ouvert | Dessiné avec un clavier factice de 300 dp. À vérifier avec le vrai clavier, sur petit écran et en police agrandie. |
| Nom et logo | Nom provisoire. La graine de l'agent sert de signe. |
| `Color.kt`, `Type.kt` | À compiler dans le projet. |
