"""Use an isolated test gateway and Redis database with real wire clients."""
import grpc
from pathlib import Path
from tempfile import TemporaryDirectory
from concurrent.futures import ThreadPoolExecutor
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


def publish(stack, slug, port, operations, scheme="http", **settings):
    version = str(uuid.uuid4())
    secret = secrets.token_hex(22)
    policy = dict(timeoutMs=settings.pop("timeoutMs",500), concurrency=8, maxBytes=65536, origin="", allow=[],
                  deny=[], cacheSeconds=60, **settings)
    route = dict(tenant=tenant, id=version, slug=slug, major=1, state="PUBLISHED",
                 upstream=f"{scheme}://93.184.216.34:{port}", operations=operations,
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
    def do_POST(self):
        assert self.path == "/verify"
        check_headers(self.headers)
        assert self.headers["X-Forge-Plugin-Trace"] == self.headers["X-Request-ID"]
        assert self.headers["X-Forge-Plugin-Verified"] == "yes"
        assert "X-Forge-Plugin-Forged" not in self.headers
        self.send_response(200)
        self.end_headers()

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


def build_plugin(stack):
    folder = Path(stack.enter_context(TemporaryDirectory()))
    classes = folder / "classes"
    services = classes / "META-INF" / "services"
    services.mkdir(parents=True)
    (services / "dev.apiforge.common.GatewayPlugin").write_text("example.ExamplePlugin\n")
    subprocess.run(["javac", "-cp", "backend/common/target/classes", "-d", classes,
                    "tests/ExamplePlugin.java"], check=True)
    jar = folder / "filter.jar"
    subprocess.run(["jar", "--create", "--file", jar, "-C", classes, "."], check=True)
    return jar


def filter_routes(stack, port):
    return {
        slug: publish(stack, slug, port, ["POST /verify"], plugins=plugins)
        for slug, plugins in [
            ("custom", ["require-idempotency", "trace-tag", "verify-trace"]),
            ("reversed", ["verify-trace", "trace-tag"]),
            ("blocked", ["maintenance"]),
            ("missing", ["unknown"]),
        ]
    }


def check_filters(port, keys):
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    try:
        for slug, expected in [("missing", 503), ("reversed", 403), ("blocked", 503),
                               ("custom", 400), ("custom", 200)]:
            headers = {"Host": host, "X-API-Key": keys[slug],
                       "X-Forge-Plugin-Trace": "spoofed", "X-Forge-Plugin-Forged": "no"}
            if expected == 200:
                headers["Idempotency-Key"] = "test:42"
            conn.request("POST", f"/{slug}/v1/verify", headers=headers)
            res = conn.getresponse()
            data = res.read()
            assert res.status == expected, (slug, res.status, data)
            if expected == 200:
                assert res.getheader("X-Forge-Plugin-Result") == "verified"
                assert res.getheader("X-Forge-Plugin-Trace") == res.getheader("X-Request-ID")
                assert res.getheader("X-Quota-Remaining") == "99"
    finally:
        conn.close()
    print("External plugin jar, order, denial, spoofing and quota checks passed")


def gateway(stack, ports, trust):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    process = subprocess.Popen([
        "java", "-Djavax.net.ssl.trustStore=" + str(trust),
        "-Djavax.net.ssl.trustStorePassword=fixture", "-Dloader.path=" + os.path.abspath("backend/gateway/target/test-classes") + "," + str(build_plugin(stack)),
        "-Dloader.main=dev.apiforge.gateway.WireHarness", "-cp",
        glob.glob("backend/gateway/target/gateway-*.jar")[0],
        "org.springframework.boot.loader.launch.PropertiesLauncher", *map(str, ports),
    ], env=dict(os.environ, SERVER_PORT=str(port), SPRING_DATA_REDIS_DATABASE="14",
                FORGE_PEPPER=pepper, FORGE_SIGNING_KEY=secrets.token_hex(32),
                FORGE_PLUGINS_ALLOWED="trace-tag,require-idempotency,maintenance,verify-trace",
                FORGE_GRPC_ENABLED="true", FORGE_STREAMS_ENABLED="true", FORGE_CACHE_ENABLED="true",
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


def rpc_server(stack):
    folder = Path(stack.enter_context(TemporaryDirectory()))
    cert, key, trust = folder / "cert.pem", folder / "key.pem", folder / "trust.p12"
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                    "-subj", "/CN=wire.test", "-addext", "subjectAltName=IP:93.184.216.34",
                    "-keyout", key, "-out", cert], stderr=subprocess.PIPE, check=True)
    subprocess.run(["keytool", "-importcert", "-noprompt", "-file", cert, "-keystore",
                    trust, "-storepass", "fixture"], check=True)

    def echo(request, context):
        meta = dict(context.invocation_metadata())
        assert "x-api-key" not in meta and "x-forge-api" not in meta
        assert meta["x-tenant-data"] == "test" and meta["x-forge-signature"]
        if request == b"denied":
            context.abort(grpc.StatusCode.PERMISSION_DENIED, "not allowed")
        context.send_initial_metadata((("x-initial", "yes"),))
        context.set_trailing_metadata((("x-final", "ok"),))
        return request

    def chat(messages, context):
        for message in messages:
            yield message

    server = grpc.server(ThreadPoolExecutor(max_workers=4))
    server.add_generic_rpc_handlers((grpc.method_handlers_generic_handler("demo.Echo", {
        "Unary": grpc.unary_unary_rpc_method_handler(echo),
        "Chat": grpc.stream_stream_rpc_method_handler(chat),
        "Collect": grpc.stream_unary_rpc_method_handler(lambda it, ctx: b"".join(it)),
        "List": grpc.unary_stream_rpc_method_handler(lambda msg, ctx: iter([msg, msg])) ,
    }),))
    port = server.add_insecure_port("127.0.0.1:0")
    credentials = grpc.ssl_server_credentials([(key.read_bytes(), cert.read_bytes())])
    secure = server.add_secure_port("127.0.0.1:0", credentials)
    server.start()
    stack.callback(server.stop, 0)
    return port, secure, trust


def check_rpc(port, key, disabled, secure):
    with grpc.insecure_channel(f"127.0.0.1:{port}",
                               options=(("grpc.default_authority", host),)) as channel:
        unary = channel.unary_unary("/demo.Echo/Unary")
        metadata = (("x-api-key", key), ("x-forge-api", "rpc/v1"), ("x-tenant-data", "test"))
        value = b"\x00\xff" * 16000
        result, call = unary.with_call(value, metadata=metadata, timeout=5)
        assert result == value
        secure_meta = (("x-api-key", secure), ("x-forge-api", "secure/v1"), ("x-tenant-data", "test"))
        assert unary(b"tls", metadata=secure_meta, timeout=5) == b"tls"
        assert dict(call.initial_metadata())["x-initial"] == "yes"
        assert dict(call.trailing_metadata())["x-final"] == "ok"
        collect = channel.stream_unary("/demo.Echo/Collect")
        assert collect(iter([b"one", b"two"]), metadata=metadata, timeout=4) == b"onetwo"
        responses = channel.unary_stream("/demo.Echo/List")
        assert list(responses(b"item", metadata=metadata, timeout=4)) == [b"item", b"item"]
        for request, headers, expected in [
            (b"x"*66000, metadata, grpc.StatusCode.RESOURCE_EXHAUSTED),
            (b"bad", metadata[:1], grpc.StatusCode.INVALID_ARGUMENT),
            (b"denied", metadata, grpc.StatusCode.PERMISSION_DENIED),
            (b"bad", metadata[1:], grpc.StatusCode.UNAUTHENTICATED),
            (b"bad", (("x-api-key", disabled), ("x-forge-api", "off/v1")),
             grpc.StatusCode.PERMISSION_DENIED),
        ]:
            try:
                unary(request, metadata=headers, timeout=4)
                raise AssertionError("RPC unexpectedly succeeded")
            except grpc.RpcError as error:
                assert error.code() == expected, error
                if request == b"denied":
                    assert error.details() == "not allowed"

        proceed = threading.Event()

        def messages():
            yield b"first"
            assert proceed.wait(3)
            yield b"second"

        calls = channel.stream_stream("/demo.Echo/Chat")(messages(), metadata=metadata, timeout=5)
        assert next(calls) == b"first"
        proceed.set()
        assert list(calls) == [b"second"]
        print("gRPC binary, metadata, status, authentication and duplex checks passed")


def run():
    with ExitStack() as stack:
        ws = stack.enter_context(serve(echo, "127.0.0.1", 0))
        threading.Thread(target=ws.serve_forever, daemon=True).start()
        socket_port = ws.socket.getsockname()[1]
        server = stack.enter_context(http.server.ThreadingHTTPServer(("127.0.0.1", 0), Events))
        threading.Thread(target=server.serve_forever, daemon=True).start()
        stack.callback(server.shutdown)
        key = publish(stack, "socket", socket_port, ["GET /echo"], streamSeconds=10)
        off = publish(stack, "off", socket_port, ["GET /echo", "POST /demo.Echo/Unary"])
        events = publish(stack, "feed", server.server_port, ["GET /events"], streamSeconds=10)
        rpc, secure, trust = rpc_server(stack)
        secure_key = publish(stack, "secure", secure, ["POST /demo.Echo/Unary"],
                             scheme="https", grpc=True, timeoutMs=4500)
        rpc_key = publish(stack, "rpc", rpc, ["POST /demo.Echo/" + m for m in ("Unary","Chat","Collect","List")],
                          grpc=True, timeoutMs=4500)
        filters = filter_routes(stack, server.server_port)
        port = gateway(stack, [socket_port, server.server_port, rpc, secure], trust)
        check_filters(port, filters)
        check_rpc(port, rpc_key, off, secure_key)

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
