"""Exercise ./dev with a new local Keycloak registration and Mailpit."""
import shutil
import json
import re
import secrets
import time
from urllib.request import urlopen
from playwright.sync_api import sync_playwright, expect

def mail(path):
    with urlopen("http://127.0.0.1:8025/api/v1/" + path, timeout=5) as response:
        return json.load(response)

def register(page):
    email = f"tester-{secrets.token_hex(6)}@example.test"
    password = secrets.token_urlsafe(24)
    page.goto("http://127.0.0.1:5173/workspace")
    page.get_by_role("button", name="Sign in", exact=True).click()
    page.get_by_role("link", name="Register").click()
    for name, value in [("email", email), ("firstName", "Local"), ("lastName", "Tester"),
                        ("password", password), ("password-confirm", password)]:
        page.locator(f'input[name="{name}"]').fill(value)
    page.locator('[type="submit"]').first.click()
    for _ in range(25):
        for msg in mail("messages")["messages"]:
            if msg["To"][0]["Address"] == email:
                body = mail("message/" + msg["ID"])["Text"]
                link = re.search(r"http://127\.0\.0\.1:8[12]80/realms/forge/login-actions/[^\s]+", body)
                assert link
                page.goto(link.group())
                return
        time.sleep(0.5)
    raise AssertionError("No verification email")

with sync_playwright() as p:
    browser = p.chromium.launch(executable_path=shutil.which("chromium") or shutil.which("google-chrome"))
    page = browser.new_page()
    page.set_default_timeout(30000)
    def button(name):
        return page.get_by_role("button", name=name, exact=True)
    register(page)
    button("Create demo workspace").click()
    page.get_by_text("Import or export policy", exact=True).click()
    button("Load current policy").click()
    editor = page.locator(".policy-document textarea")
    expect(editor).to_have_value(re.compile("cacheSeconds"))
    policy = json.loads(editor.input_value())
    policy["policy"]["cacheSeconds"] = 60
    policy["policy"]["ai"] = True
    policy["policy"]["grpc"] = True
    policy["policy"]["streamSeconds"] = 120
    for invalid in [["unknown"], ["trace-tag", "trace-tag"]]:
        policy["policy"]["plugins"] = invalid
        editor.fill(json.dumps(policy))
        with page.expect_response(lambda r: r.url.endswith("/configuration/preview")) as preview:
            button("Preview changes").click()
        assert preview.value.status == 400
    policy["policy"]["plugins"] = ["require-idempotency"]
    editor.fill(json.dumps(policy))
    button("Preview changes").click()
    button("Apply reviewed policy").click()
    expect(page.locator('[name="cacheSeconds"]')).to_have_value("60")
    expect(page.locator('[name="streamSeconds"]')).to_have_value("120")
    expect(page.locator('[name="grpc"]')).to_be_checked()
    for attempt in range(20):
        button("Check deployment").click()
        if page.get_by_text(re.compile("Gateway ID .*:2:CLOSED")).count():
            break
        time.sleep(0.5)
    else:
        raise AssertionError("Gateway revision 2 did not load")
    page.get_by_placeholder("Application name").fill("Tests")
    button("Create app").click()
    button("Subscribe").click()
    button("Generate key").click()
    key = page.locator("dialog code").inner_text()
    button("Dismiss").click()
    page.get_by_text("Documentation and console", exact=True).click()
    page.get_by_text("Streaming clients", exact=True).click()
    expect(page.get_by_label("Receive server-sent events")).to_be_visible()
    expect(page.get_by_text("from websockets.sync.client", exact=False)).to_be_visible()
    def send(scenario, status):
        if scenario:
            page.get_by_label("Sandbox response").select_option(scenario)
        page.get_by_placeholder("id", exact=True).fill("7")
        page.get_by_label("API key or token").fill(key)
        with page.expect_response(lambda response: "/try/" in response.url) as result:
            button("Send request").click()
        assert result.value.status == status, result.value.status
        return result.value
    response = send("", 200)
    assert response.headers.get("x-forge-cache") == "MISS"
    assert response.json()["name"] == "Milo"
    hit = send("", 200)
    assert hit.headers.get("x-forge-cache") == "HIT"
    assert hit.headers["x-request-id"] != response.headers["x-request-id"]
    assert send("404.missing", 404).json()["message"] == "Pet not found"
    button("Add parameter").click()
    page.get_by_label("Parameter name 1").fill("tag")
    page.get_by_label("Parameter value 1").fill("red & blue")
    query = send("", 200)
    assert query.url.endswith("?tag=red+%26+blue")
    assert query.headers.get("x-forge-cache") == "MISS"
    with page.expect_download() as download:
        button("Export Postman collection").click()
    raw = download.value.path().read_text()
    assert key not in raw and "Milo" not in raw
    doc = json.loads(raw)
    variables = {item["key"]: item["value"] for item in doc["variable"]}
    assert variables["apiKey"] == "" and variables["path_id"] == ""
    tenant = page.get_by_label("Current workspace").input_value()
    assert variables["baseUrl"] == f"http://{tenant}.localhost:8081/directory/v1"
    assert len(doc["item"]) == 3
    scenario = next(i["request"] for i in doc["item"] if i["name"].endswith("404.missing"))
    headers = {h["key"]: h["value"].replace("{{apiKey}}", key) for h in scenario["header"]}
    headers["Host"] = tenant + ".localhost"
    url = scenario["url"].replace("{{baseUrl}}", variables["baseUrl"]).replace("{{path_id}}", "7")
    assert url == variables["baseUrl"] + "/pets/7"
    time.sleep(1)
    result = page.request.get(url.replace(tenant + ".localhost", "127.0.0.1"), headers=headers)
    assert result.status == 404 and result.json()["message"] == "Pet not found"
    page.get_by_text("AI token usage · last 30 days", exact=True).click()
    for attempt in range(25):
        button("Refresh token totals").click()
        if page.get_by_text("16 input · 6 output tokens", exact=True).count():
            break
        time.sleep(0.5)
    else:
        raise AssertionError("Expected two metered successes, excluding cache and 404s")
    page.get_by_text("Unusual key traffic", exact=True).click()
    page.get_by_label("Minimum requests").fill("5")
    for attempt in range(20):
        with page.expect_response(lambda r: "/analytics/anomalies?" in r.url) as report:
            button("Check for spikes").click()
        assert report.value.ok, report.value.status
        rows = report.value.json()["rows"]
        if rows and rows[0]["calls"] == 5:
            break
        time.sleep(0.5)
    else:
        raise AssertionError("Expected the five calls on the new key")
    expect(page.get_by_text("5 requests in five minutes", exact=True)).to_be_visible()
    button("Inspect requests").click()
    expect(page.get_by_text("Latest 5 matching requests", exact=True)).to_be_visible()
    page.get_by_text("Gateway policy", exact=True).click()
    expect(button("Remove require-idempotency")).to_be_visible()
    page.get_by_label("Add filter").select_option("trace-tag")
    button("Move trace-tag up").click()
    expect(button("Move trace-tag up")).to_be_disabled()
    page.get_by_label("Add filter").select_option("maintenance")
    button("Remove maintenance").click()
    with page.expect_response(lambda r: r.url.endswith("/policy")) as saved:
        button("Save policy").click()
    assert saved.value.ok
    for _ in range(20):
        button("Check deployment").click()
        if page.get_by_text(re.compile("Gateway ID .*:3:CLOSED")).count():
            break
        time.sleep(.5)
    else:
        raise AssertionError("Plugin revision did not load")
    tagged = send("", 200)
    assert tagged.headers["x-forge-plugin-trace"] == tagged.headers["x-request-id"]
    browser.close()
