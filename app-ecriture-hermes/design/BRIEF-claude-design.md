# Atelier : dossier pour Claude Design

« Atelier » est un nom provisoire. Conçois les maquettes d'une application Android native, en français, thèmes clair et sombre.

## 1. Le produit

**Tu arrives avec une idée, tu repars avec une histoire construite, dans le format qui lui va.**

La personne a beaucoup d'idées et voit souvent l'ensemble, mais elle cale au moment de développer. Elle ne sait pas toujours si son idée est une nouvelle, un roman, un film, une série ou un jeu. Elle utilise son téléphone, souvent d'une main, par petites séances de dix minutes, parfois en dictant.

Un agent l'aide : il repère le plus gros trou de l'histoire et pose **une seule question à la fois**, avec trois pistes. Il ne rédige pas l'histoire à sa place.

L'application s'arrête au plan détaillé, scène par scène. Ce n'est ni un traitement de texte, ni un logiciel de scénario, ni un moteur de jeu.

**En cas de doute, une règle tranche :** l'histoire reste celle de la personne. On doit toujours voir qui a décidé quoi.

## 2. Règles à respecter partout

1. **Une histoire = un carnet fermé.** Discussion, personnages et plan ne se mélangent jamais. Le titre de l'histoire ouverte reste toujours visible.
2. **Ce que la personne dit est noté tout de suite**, avec un message « Annuler ».
3. **Ce que l'agent invente est une proposition** : Garder, Modifier ou Jeter. Elle se distingue nettement du reste, sans dépendre de la seule couleur.
4. **Ce qui est dit avec un doute** (« peut-être », « je crois ») est noté « à confirmer ».
5. **« Je ne sais pas » est une vraie réponse**, toujours à portée de pouce.
6. **La réponse libre passe avant les pistes.** Les pistes servent à réagir, ce n'est pas un questionnaire à choix multiples.
7. **Le format se choisit d'un geste**, jamais en l'écrivant dans la discussion.
8. Une action principale par écran. Jamais de succès affiché avant qu'il soit confirmé.
9. Pas de score, de série de jours, de culpabilisation ni de compteur de mots.

## 3. Navigation

**Accueil**, deux onglets en bas :
- **Histoires** : les histoires en cours, en pause, en réserve, terminées.
- **Idées** : les idées déposées en vrac, pas encore rangées.

Un bouton **« Déposer une idée »** est accessible depuis les deux. Les réglages s'ouvrent par une icône en haut.

**Dans une histoire**, trois vues :
- **Discussion** : la question du moment et les échanges.
- **Carnet** : le cœur, les personnages, les lieux, les règles, les décisions, les trous.
- **Plan** : verrouillé tant que le format n'est pas choisi, avec une phrase qui dit pourquoi.

Tu peux proposer une meilleure navigation si tu expliques ce qu'elle améliore.

## 4. Écrans et états

### A. Première ouverture
- `connexion` : adresse du service et code d'accès. États : vide, vérification, refusé, pas de réseau.
- `bienvenue` : une page. Ce que fait l'app, et une phrase claire : le contenu du carnet est envoyé à un service d'IA à chaque échange.

### B. Déposer une idée
- `depot` : clavier ou micro, prêt en moins de 5 secondes, aucun champ à remplir.
- `depot-dictee` : écoute en cours, le texte apparaît au fur et à mesure. Préciser si la voix reste sur le téléphone ou passe par le réseau.
- `depot-hors-ligne` : gardée sur le téléphone, envoyée plus tard.

### C. Idées
- `idees` : la liste, chaque idée telle qu'elle a été dite, avec sa date.
- `idees-vide`
- `idee-ranger` : l'agent suggère « Nouvelle histoire » ou une histoire existante ; la personne choisit, ou laisse là.

### D. Histoires
- `histoires` : par état. Chaque carte montre le titre, une ligne de résumé, le format ou « format à trouver », et **le prochain pas** (la question en attente).
- `histoires-vide`
- `histoires-quatrieme` : ouvrir une quatrième histoire active. L'app propose d'en mettre une en pause ; « Continuer quand même » reste possible.
- `histoire-menu` : renommer, pause, terminer, relances, exporter, supprimer (avec confirmation).

### E. Discussion (l'écran le plus important)
- `discussion-question` : une question bien lisible, le champ de réponse libre avec micro, trois pistes, « Je ne sais pas ».
- `discussion-piste` : une piste touchée devient le début d'une réponse à tordre.
- `discussion-note` : ce qui vient d'être noté, avec les mots exacts de la personne et « Annuler ».
- `discussion-proposition` : proposition de l'agent (Garder, Modifier, Jeter).
- `discussion-revision` : proposition qui remplace une scène existante, avant et après.
- `discussion-alerte` : l'agent signale une contradiction ou un point faible, et dit pourquoi.
- `discussion-attente` : l'agent réfléchit, 10 à 25 secondes. La personne peut lire son carnet pendant ce temps.
- `discussion-erreur` : réponse impossible. Le message est conservé, « Réessayer ».
- `discussion-passage` : court passage écrit par l'agent à la demande, clairement marqué comme venant de lui.
- `discussion-historique` : relire les anciens échanges sans gêner la question du moment.

### F. Choisir le format
- `format-conseil` : l'agent demande d'abord si la personne imagine déjà une forme, puis conseille un format avec ses raisons tirées de l'histoire, et un second choix. Les cinq formats restent choisissables.
- `format-changer` : le cœur, les personnages et les lieux restent ; l'ancien plan est archivé.

| Format | Ce qui le désigne |
|---|---|
| Nouvelle | un seul effet, une seule bascule |
| Roman | l'essentiel se passe dans les personnages |
| Film | un grand trajet, qui se voit à l'image |
| Série | une situation qui recrée des problèmes |
| Jeu | l'intérêt vient de ce que le joueur fait ou choisit |

### G. Carnet
- `carnet` : le cœur en haut (qui veut quoi, ce qui l'empêche, ce qui change, la fin), puis le reste.
- `carnet-debut` : presque vide, sans donner une impression d'échec.
- `carnet-element` : détail et modification, avec l'origine (« Tu l'as dit » et la citation, ou « Proposé par l'agent, gardé par toi »).
- `carnet-trous` : ce qui manque ou reste à confirmer. Toucher un trou ouvre la question correspondante.

### H. Plan
- `plan-verrouille`
- `plan-nouvelle` : une suite de scènes.
- `plan-film` : actes, séquences, scènes.
- `plan-roman` : parties, chapitres, scènes. **À montrer avec 40 scènes**, repliables.
- `plan-serie` : ce qui relance chaque épisode, puis saison, épisodes, scènes.
- `plan-jeu` : une carte de situations reliées par des choix, utilisable au doigt sur 412 dp. Montrer 15 situations, deux fins et **un choix qui ne mène nulle part**. Prévoir aussi une vue liste.
- `situation-jeu` : ce que fait le joueur, et ses choix avec leur destination.
- `scene` : lieu, qui est là, ce que chacun veut, ce qui change, notes.
- `plan-reordonner` : déplacer une scène par glisser, avec aussi « Monter » et « Descendre ».

### I. Le reste
- `notification` : une question, une histoire. « Alice dit « c'est ça » au répondeur. Le voulait-elle ? »
- `relances` : activées histoire par histoire, coupées au départ. Une notification par jour au maximum. Sans réponse, l'app n'insiste pas.
- `export` : Markdown et Word pour tous ; Fountain (format texte de scénario) pour film et série.
- `reglages` : connexion, heure des relances, thème, confidentialité.
- `hors-ligne` : lecture et dépôt possibles, discussion en attente.

## 5. Contenu réel à utiliser

N'utilise pas de faux texte. Ces exemples viennent d'un essai avec des histoires inventées.

**Histoire 1, active, nouvelle : « Le répondeur »**
- Résumé : Alice reçoit chaque dimanche les messages d'un vieux monsieur qui croit parler à sa fille.
- Cœur : elle attend le dimanche ; elle se tait parce qu'elle ne parle plus à son père ; un dimanche, rien n'arrive ; ensuite elle guette, et ça l'énerve.
- Question : « Dans le message du premier dimanche, qu'est-ce qui fait que son « j'ai rien dit de faux » commence à coincer ? »
- Pistes :
  - « Il remercie sa fille de l'écouter : le silence d'Alice devient une réponse. »
  - « Il pose une question, puis attend longtemps dans le vide avant de raccrocher. »
  - « Rien de spécial : il parle de sa soupe, et elle s'aperçoit qu'elle a coupé la radio pour l'entendre. »
- Réponse : « La soupe et la radio, oui. Le remerciement c'est trop, ça appuie. Ou alors elle dit « pas trop de sel » toute seule dans sa cuisine, et là elle a dit quelque chose, même s'il l'entend pas. »
- Scènes, dans l'ordre : Elle n'a rien dit · Pas trop de sel · Le dimanche muet · Quel imbécile
- Révision de « Pas trop de sel » : avant, « Elle a coupé la radio puis parlé » ; après, « Elle a parlé comme à son père : elle le sait, et remet la radio pour ne pas s'y arrêter ».
- Alerte : « Alice doit avoir appris quelque part qu'il a de la tension. Glisse-le dans un message précédent, en passant. »
- Trou : comment ça s'est arrêté entre Alice et son père.

**Histoire 2, active, film : « Train de nuit »**
- Résumé : à chaque gare, quelqu'un doit descendre, sinon le train ne repart pas. Alice est contrôleuse, c'est elle qui choisit.
- Conseil de l'agent : roman, second choix jeu. Choix de la personne : film, « son visage quand ils disent qu'elle est juste, et elle qui répond rien ».
- Scènes : Sans un mot · La règle · Sans elle · Non · Pourquoi moi ?
- À confirmer : personne ne sait ce qu'il y a sur le quai.

Les deux héroïnes s'appellent Alice : c'est voulu, les carnets ne doivent pas se confondre.

**Pour `plan-jeu`, `plan-roman` et `plan-serie`**, invente un contenu crédible (par exemple « Train de nuit » en version jeu) : l'essai n'a pas couvert ces formats.

**Idées en vrac**
- « un village où tout le monde a oublié le même jour »
- « une voleuse qui rend les objets, mais jamais aux bons propriétaires »
- « je sais pas, un truc avec une piscine vide »

## 6. Direction visuelle

- **Intention :** un atelier calme, où les mots de la personne sont ce qu'on voit en premier. La question du moment doit se lire comme une vraie question, pas comme une bulle de chat parmi d'autres.
- **À éviter :** les étincelles et dégradés violets des apps d'IA, la fausse feuille de papier, la machine à écrire, la plume.
- L'app a sa propre identité et ne reprend pas le style de mes autres apps.
- L'agent n'a pas d'avatar humain. Un signe discret suffit pour dire « ceci vient de lui ».
- Chaque histoire a un repère visuel stable (couleur **et** motif ou initiale) pour savoir où l'on est.

**Commence par deux directions visuelles différentes, sur `discussion-question` et `histoires` seulement.** J'en choisis une, puis tu déclines les autres écrans.

## 7. Contraintes

- Gabarit 412 × 915 dp, composants compatibles Material 3 et Jetpack Compose.
- Zones tactiles de 48 dp au moins, texte courant de 16 sp au moins, contraste AA, tailles de police jusqu'à × 1,3 sans texte coupé.
- Aucune information portée par la seule couleur. Animations supprimées si le téléphone réduit les mouvements.
- Icônes en SVG de type Material Symbols, jamais d'emoji.
- Tutoiement, phrases courtes et concrètes. Dire « le cœur », « les trous », « à confirmer », pas de jargon de scénariste.
- Actions principales dans la moitié basse de l'écran, clavier ouvert compris.

## 8. Parcours à rendre cliquables

1. **D'une idée à un format :** déposer en dictant → ranger comme nouvelle histoire → deux questions → conseil de format → choisir un autre format que celui conseillé.
2. **Développer :** ouvrir « Le répondeur » → toucher une piste → la tordre → voir la note et la révision → garder → voir le plan changer.
3. **Je ne sais pas :** répondre « Je ne sais pas » → le trou est noté → question suivante → retrouver le trou dans le carnet.
4. **Quatrième histoire :** ouvrir → avertissement → mettre une histoire en pause.

## 9. Livraison attendue

- Chaque écran en clair et en sombre, nommé comme en §4.
- Une page de composants : question, piste, note, proposition, révision, alerte, scène, élément à confirmer, trou, choix de jeu.
- Les couleurs, typographies, espacements et rayons en `tokens.json`, plus `Color.kt` et `Type.kt`.
- Les sources HTML des maquettes.
- Un court `SPEC.md` : règles d'usage, états, et toute différence avec ce dossier.
