"""Run with Playwright against a local portal on port 5173."""
import shutil
from playwright.sync_api import sync_playwright, expect

with sync_playwright() as driver:
    browser = driver.chromium.launch(executable_path=shutil.which("chromium") or shutil.which("google-chrome"))
    for width in [390, 1280]:
        page = browser.new_page(viewport={"width": width, "height": 800})
        page.goto("http://127.0.0.1:5173/")
        expect(page.get_by_role("heading", name="API catalog")).to_be_visible()
        page.get_by_role("button", name="Upstream", exact=True).click()
        expect(page.get_by_role("button", name="Upstream", exact=True)).to_have_attribute("aria-pressed","true")
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        if width == 390:
            page.get_by_label("Toggle navigation").click()
        page.get_by_role("link", name="Service status", exact=True).click()
        expect(page.get_by_text("Usage worker")).to_be_visible()
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        if width == 390:
            page.get_by_label("Toggle navigation").click()
        page.get_by_role("link", name="Catalog", exact=True).focus()
        page.keyboard.press("Enter")
        expect(page.get_by_role("heading", name="API catalog")).to_be_visible()
        page.close()
    browser.close()
