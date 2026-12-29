"""Run against the isolated ./dev broker fixture only."""
import shutil
import uuid

from playwright.sync_api import expect, sync_playwright


with sync_playwright() as driver:
    browser = driver.chromium.launch(
        executable_path=shutil.which("chromium") or shutil.which("google-chrome")
    )
    page = browser.new_page()
    page.goto("http://127.0.0.1:5173/workspace")

    def button(name):
        return page.get_by_role("button", name=name, exact=True)

    button("Sign in with company").click()
    page.wait_for_url("http://127.0.0.1:8280/realms/company/**")
    page.locator("#username").fill("local-broker")
    page.locator("#password").fill("local-fixture-only")
    page.locator("#kc-login").click()
    name = "SSO " + str(uuid.uuid4())
    page.get_by_placeholder("Workspace name").fill(name)
    button("Create workspace").click()
    expect(page.get_by_label("Current workspace").locator("option:checked")).to_contain_text(name)
    page.get_by_text("Workspace single sign-on", exact=True).click()
    page.on("dialog", lambda dialog: dialog.accept())
    button("Require company").click()
    expect(page.get_by_text("Required provider · company", exact=True)).to_be_visible()
    button("Remove SSO requirement").click()
    expect(page.get_by_text("Required provider · None", exact=True)).to_be_visible()
    browser.close()
