"""`store: false` still leaves a conversation in the agent's profile: the relay erases it after each answer."""
import json
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer

import pytest
from gaston.reasoning.hermes import _post_json


@pytest.fixture
def gateway():
    seen = []

    class Handler(BaseHTTPRequestHandler):
        session = "api-7"
        delete_status = 200

        def do_POST(self):
            self.rfile.read(int(self.headers["Content-Length"]))
            seen.append(("POST", self.path))
            self.send_response(200)
            if self.session:
                self.send_header("X-Hermes-Session-Id", self.session)
            self.end_headers()
            self.wfile.write(json.dumps({"status": "completed"}).encode())

        def do_DELETE(self):
            seen.append(("DELETE", self.path, self.headers["Authorization"]))
            self.send_response(self.delete_status)
            self.end_headers()

        def log_message(self, *_):
            pass

    server = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    yield Handler, seen, f"http://127.0.0.1:{server.server_port}/p/intendant/v1/responses"
    server.shutdown()
    server.server_close()


def _ask(url):
    return _post_json("POST", url, headers={"Authorization": "Bearer k"}, json={}, timeout=5)


def test_the_conversation_is_erased_with_the_same_key(gateway):
    _, seen, url = gateway
    assert _ask(url) == {"status": "completed"}
    assert seen[1:] == [("DELETE", "/p/intendant/api/sessions/api-7", "Bearer k")]


def test_a_failed_erasure_keeps_the_answer_and_is_logged(gateway, caplog):
    handler, _, url = gateway
    handler.delete_status = 500
    assert _ask(url) == {"status": "completed"}
    assert "gaston_conversation_left" in caplog.text
    assert "api-7" not in caplog.text


def test_an_id_cannot_leave_the_sessions_path(gateway):
    handler, seen, url = gateway
    handler.session = "../x/1"
    _ask(url)
    assert seen[1][1] == "/p/intendant/api/sessions/..%2Fx%2F1"


def test_nothing_to_erase_without_an_id(gateway):
    handler, seen, url = gateway
    handler.session = ""
    _ask(url)
    assert [call[0] for call in seen] == ["POST"]
