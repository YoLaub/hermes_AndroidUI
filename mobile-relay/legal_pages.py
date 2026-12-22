"""Public privacy and terms pages of the household budget (SPEC-bank-sync): Enable Banking asks for both URLs when
registering the production application. Plain French, no tracking, no external resource."""
from fastapi import APIRouter
from fastapi.responses import HTMLResponse

router = APIRouter()

_STYLE = "font-family:sans-serif;line-height:1.5;padding:24px;max-width:680px;margin:auto;color:#15191F"


def _page(title: str, body: str) -> HTMLResponse:
    return HTMLResponse(f'<!doctype html><html lang="fr"><head><meta charset="utf-8">'
                        f'<meta name="viewport" content="width=device-width, initial-scale=1"><title>{title}</title>'
                        f'</head><body style="{_STYLE}"><h1>{title}</h1>{body}</body></html>')


@router.get("/privacy", response_class=HTMLResponse)
def privacy() -> HTMLResponse:
    return _page("Politique de confidentialité", """
<p>Ce service est l'outil de budget privé d'un seul foyer. Il n'est pas proposé au public.</p>
<h2>Données lues</h2>
<p>Quand un membre du foyer relie l'un de ses propres comptes, le service lit en <strong>lecture seule</strong>, par
l'intermédiaire d'Enable Banking (prestataire agréé d'information sur les comptes), le nom du compte, son solde et ses
opérations (date, montant, libellé). Il ne peut ni payer, ni virer, ni modifier quoi que ce soit à la banque.</p>
<h2>Conservation</h2>
<p>Les données sont gardées sur le serveur privé du foyer, dans une base <strong>chiffrée</strong>. Elles servent
uniquement à tenir le budget du foyer : catégories, soldes, prévisions et bilans, consultés dans l'application du
foyer et préparés par l'assistant du foyer, qui s'appuie sur un service de modèle d'IA.</p>
<h2>Partage</h2>
<p>Les données ne sont ni vendues ni communiquées à <strong>aucun tiers</strong> en dehors de la banque, d'Enable
Banking et du service d'IA cités ci-dessus, et seulement pour ces usages.</p>
<h2>Durée et retrait</h2>
<p>L'accord donné à la banque dure au plus 180 jours. Il peut être retiré à tout moment : bouton <strong>Délier</strong>
dans l'application (Aperçu, Banques reliées), ou directement auprès de la banque. Les opérations déjà lues restent dans
le budget du foyer jusqu'à ce qu'il les supprime.</p>
""")


@router.get("/terms", response_class=HTMLResponse)
def terms() -> HTMLResponse:
    return _page("Conditions d'utilisation", """
<p>Ce service est réservé à l'<strong>usage personnel</strong> d'un seul foyer, pour ses propres comptes. Il n'est ni
vendu ni proposé à d'autres personnes.</p>
<p>La liaison bancaire est en <strong>lecture seule</strong> : elle ne permet aucun paiement ni virement. Chaque membre
du foyer ne relie que des comptes dont il est titulaire, en donnant lui-même son accord auprès de sa banque.</p>
<p>Les chiffres affichés viennent de la banque et des pièces du foyer ; ils ne remplacent pas un conseil financier,
fiscal ou juridique.</p>
<p>L'accès peut être coupé à tout moment avec le bouton <strong>Délier</strong> de l'application, ou auprès de la
banque. Voir aussi la <a href="/privacy">politique de confidentialité</a>.</p>
""")
