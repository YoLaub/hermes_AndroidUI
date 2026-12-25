"""Where an item stands in the shop, and where it goes at home. Fixed words, no model call: an unknown item is "Autres"."""
from gaston.domain.shopping_gap import label_words

OTHER = "Autres"
FROZEN = "Surgelés"
# On a tie the first aisle wins: "jus de pomme" is a drink, "compote de pommes" a grocery.
_WORDS = {
    "Hygiène et maison": """liquide vaisselle, lessive, adoucissant, éponge, savon, shampoing, shampooing, dentifrice, gel douche,
        papier toilette, papier cuisson, papier aluminium, essuie-tout, sopalin, mouchoir, sac poubelle, javel, couche, coton,
        déodorant, film alimentaire, pile, ampoule, nettoyant""",
    "Boissons": "eau, jus, sirop, soda, limonade, vin, bière, cidre, café, thé, tisane, infusion, lait d'avoine, lait d'amande, lait de soja",
    "Épicerie": """riz, pâte, spaghetti, penne, coquillette, semoule, quinoa, boulgour, lentille, pois chiche, haricot rouge, farine, sucre, sel,
        poivre, huile, vinaigre, moutarde, ketchup, mayonnaise, sauce, bouillon, épice, curry, cumin, paprika, conserve, thon, sardine,
        olive, maïs, confiture, miel, chocolat, cacao, levure, céréale, muesli, biscuit, gâteau, chips, compote, purée, soupe, coulis,
        concentré, lait de coco, beurre de cacahuète, noix, amande, noisette, raisin sec, fécule, chapelure, vanille, flocon""",
    "Boulangerie": "pain, baguette, brioche, croissant, viennoiserie, pain de mie, wrap, tortilla, pita, burger",
    "Crèmerie": """lait, beurre, crème, fromage, yaourt, œuf, mozzarella, emmental, cheddar, gruyère, comté, parmesan, chèvre, feta,
        ricotta, mascarpone, petit suisse, margarine, pâte feuilletée, pâte brisée, pâte à pizza""",
    "Viandes et poissons": """viande, poulet, dinde, bœuf, porc, veau, agneau, canard, steak, escalope, saucisse, jambon, lardon, bacon, chorizo,
        poisson, saumon, cabillaud, colin, truite, crevette, moule, merguez""",
    "Fruits et légumes": """fruit, légume, pomme, poire, banane, orange, citron, clémentine, mandarine, kiwi, fraise, framboise, raisin, melon,
        pêche, abricot, prune, ananas, mangue, avocat, tomate, courgette, aubergine, poivron, concombre, carotte, pomme de terre,
        patate, oignon, échalote, ail, poireau, chou, brocoli, chou-fleur, épinard, salade, laitue, haricot vert, petit pois,
        champignon, potimarron, courge, potiron, butternut, navet, radis, betterave, céleri, fenouil, endive, asperge, artichaut,
        persil, basilic, coriandre, ciboulette, menthe, thym, laurier, gingembre""",
}
AISLES = ("Fruits et légumes", "Crèmerie", "Boulangerie", "Viandes et poissons", "Épicerie", "Boissons", FROZEN, "Hygiène et maison", OTHER)
_PHRASES = [(aisle, label_words(phrase)) for aisle, phrases in _WORDS.items() for phrase in phrases.split(",")]
_FROZEN_WORDS = label_words("surgelé surgelée glace glaçon")
_HOME = {"Crèmerie": "frigo", "Viandes et poissons": "frigo", FROZEN: "congélateur", "Hygiène et maison": "maison", OTHER: "maison"}


def aisle_of(label: str, category: str | None = None) -> str:
    """The aisle named by the longest known phrase of the label, else the one Gaston's free-text category names."""
    if category in AISLES:
        return category
    for text in (label, category or ""):
        words = label_words(text)
        if words & _FROZEN_WORDS:
            return FROZEN
        known = [(aisle, phrase) for aisle, phrase in _PHRASES if phrase <= words]
        if known:
            return max(known, key=lambda entry: len(entry[1]))[0]
    return OTHER


def home_location(label: str, category: str | None = None) -> str:
    """Where an item the family never stored is put down; a parent moves it if that is wrong."""
    return _HOME.get(aisle_of(label, category), "cellier")
