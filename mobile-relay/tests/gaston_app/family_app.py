"""The family routes on their own, without the relay: its token check is tested in test_gaston_relay.py."""
from fastapi import FastAPI
from gaston.app_routes import family_router

app = FastAPI()
app.include_router(family_router, prefix="/api/gaston")
