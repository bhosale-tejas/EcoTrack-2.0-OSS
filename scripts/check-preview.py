from playwright.sync_api import sync_playwright
with sync_playwright() as p:
    b = p.chromium.launch(executable_path='/usr/bin/chromium', headless=True)
    for width in [360, 1280]:
        page = b.new_page(viewport={'width': width, 'height': 850})
        page.goto('http://localhost:5173/')
        page.get_by_text('Gateway connected').wait_for(timeout=12000)
        assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
        for role in ['Citizen', 'Worker', 'Seller', 'Administrator']:
            page.get_by_text(role, exact=True).click()
            route = "admin" if role == "Administrator" else role.lower()
            page.wait_for_url("http://localhost:5173/" + route)
            page.get_by_role("link", name="Sign in", exact=True).wait_for()
            assert not page.get_by_text("Your profile", exact=True).count()
            page.go_back()
        print(width, 'passed')
    b.close()
