"""Use an isolated test gateway and Redis database with real wire clients."""
import glob
import hmac
import http.client
import http.server
import json
import os
import secrets
import socket
import subprocess
import threading
import time
import uuid
from contextlib import ExitStack

from websockets.exceptions import InvalidStatus
from websockets.sync.client import connect
from websockets.sync.server import serve

tenant = str(uuid.uuid4())
host = tenant + ".localhost"
pepper = secrets.token_hex(32)
resume = threading.Event()


def redis(*args):
    return subprocess.check_output(
        ["docker", "compose", "exec", "-T", "redis", "redis-cli", "-n", "14", *args],
        text=True,
    ).strip()


def publish(stack, slug, port, operations, **settings):
    version = str(uuid.uuid4())
    secret = secrets.token_hex(22)
    policy = dict(timeoutMs=500, concurrency=8, maxBytes=65536, origin="", allow=[],
                  deny=[], cacheSeconds=60, **settings)
    route = dict(tenant=tenant, id=version, slug=slug, major=1, state="PUBLISHED",
                 upstream=f"http://93.184.216.34:{port}", operations=operations,
                 revision=1, policy=policy)
    grant = dict(tenant=tenant, version=version, subscription=version, environment="live",
                 methods="GET,POST", rate=20, burst=30, quota=100, soft=False,
                 expires=int(time.time()) + 180,
                 digest=hmac.digest(pepper.encode(), secret.encode(), "sha256").hex())
    cache = f"forge:key:{tenant}:{version}"
    stack.callback(redis, "HDEL", "forge:routes:v1", version)
    stack.callback(redis, "DEL", cache, f"used:{tenant}:{version}")
    redis("HSET", "forge:routes:v1", version, json.dumps(route))
    redis("SET", cache, json.dumps(grant), "EX", "180")
    return f"apf_live_{version}_{secret}"


def check_headers(headers):
    assert "X-API-Key" not in headers and "Cookie" not in headers
    assert headers["X-Forge-Signature"]


def echo(ws):
    check_headers(ws.request.headers)
    assert ws.request.path == "/echo"
    for message in ws:
        ws.send(message)


class Events(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        check_headers(self.headers)
        assert self.path == "/events"
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.end_headers()
        self.wfile.write(b"id: 7\ndata: " + self.headers["Last-Event-ID"].encode() + b"\n\n")
        self.wfile.flush()
        if resume.wait(5):
            self.wfile.write(b"data: done\n\n")


def gateway(stack, ports):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    process = subprocess.Popen([
        "java", "-Dloader.path=" + os.path.abspath("backend/gateway/target/test-classes"),
        "-Dloader.main=dev.apiforge.gateway.WireHarness", "-cp",
        glob.glob("backend/gateway/target/gateway-*.jar")[0],
        "org.springframework.boot.loader.launch.PropertiesLauncher", *map(str, ports),
    ], env=dict(os.environ, SERVER_PORT=str(port), SPRING_DATA_REDIS_DATABASE="14",
                FORGE_PEPPER=pepper, FORGE_SIGNING_KEY=secrets.token_hex(32),
                FORGE_STREAMS_ENABLED="true", FORGE_CACHE_ENABLED="true",
                SPRING_KAFKA_LISTENER_AUTO_STARTUP="false"))
    stack.callback(process.wait, timeout=35)
    stack.callback(process.terminate)
    for _ in range(180):
        assert process.poll() is None
        try:
            conn = http.client.HTTPConnection("127.0.0.1", port, timeout=2)
            conn.request("GET", "/off/v1/echo", headers={"Host": host})
            if conn.getresponse().status == 401:
                return port
        except OSError:
            pass
        finally:
            conn.close()
        time.sleep(.25)
    raise AssertionError("Gateway failed to start")


def run():
    with ExitStack() as stack:
        ws = stack.enter_context(serve(echo, "127.0.0.1", 0))
        threading.Thread(target=ws.serve_forever, daemon=True).start()
        socket_port = ws.socket.getsockname()[1]
        server = stack.enter_context(http.server.ThreadingHTTPServer(("127.0.0.1", 0), Events))
        threading.Thread(target=server.serve_forever, daemon=True).start()
        stack.callback(server.shutdown)
        key = publish(stack, "socket", socket_port, ["GET /echo"], streamSeconds=10)
        off = publish(stack, "off", socket_port, ["GET /echo"])
        events = publish(stack, "feed", server.server_port, ["GET /events"], streamSeconds=10)
        port = gateway(stack, [socket_port, server.server_port])

        def open_socket(slug, credential):
            return connect(f"ws://{host}:{port}/{slug}/v1/echo", sock=socket.create_connection(("127.0.0.1", port)),
                           additional_headers={"X-API-Key": credential, "Cookie": "test=1"},
                           proxy=None, open_timeout=5, close_timeout=2)

        for slug, credential, status in [("off", off, 403), ("socket", "bad", 401)]:
            try:
                open_socket(slug, credential)
                raise AssertionError("Unexpected upgrade")
            except InvalidStatus as error:
                assert error.response.status_code == status, error.response
        with open_socket("socket", key) as client:
            for frame in ["hello", b"\x00\xff"]:
                client.send(frame)
                assert client.recv(timeout=4) == frame

        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=4)
        stack.callback(conn.close)
        headers = {"Host": host, "X-API-Key": events, "Last-Event-ID": "6"}
        conn.request("GET", "/feed/v1/events", headers=headers)
        rejected = conn.getresponse()
        assert rejected.status == 406
        rejected.read()
        headers["Accept"] = "text/event-stream"
        conn.request("GET", "/feed/v1/events", headers=headers)
        response = conn.getresponse()
        assert response.status == 200 and response.getheader("Cache-Control") == "no-store"
        assert response.readline() == b"id: 7\n" and response.readline() == b"data: 6\n"
        time.sleep(.6)
        resume.set()
        assert response.read() == b"\ndata: done\n\n"
        print("WebSocket and SSE checks passed")


if __name__ == "__main__":
    run()
