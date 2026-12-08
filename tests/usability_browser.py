"""Navigation, error-recovery and destructive-action usability checks on a demo DB."""
import os
from playwright.sync_api import sync_playwright, expect

BASE = os.environ.get('PETCARE_TEST_URL', 'http://127.0.0.1:8002')
with sync_playwright() as p:
    browser = p.chromium.launch(headless=True)
    context = browser.new_context(locale='ru-RU', viewport={'width':375,'height':812}, reduced_motion='reduce')
    response = context.request.post(BASE+'/api/v1/auth/demo-login/1', headers={'X-PetCare-Browser': '1'})
    assert response.ok
    # The navigation assertions below check theme colors without seasonal decorations.
    context.add_init_script("window.__PETCARE_TEST__=true; localStorage.setItem('petcare.newYear', 'off');")
    page=context.new_page(); errors=[]
    page.on('pageerror',lambda error:errors.append(str(error)))
    page.goto(BASE); page.wait_for_load_state('networkidle');page.wait_for_function('() => state.pets.length > 0')
    page.evaluate('syncServerData(true)')  # Wait for a complete server snapshot.
    snapshot=page.evaluate('''async () => {
        await Promise.all([syncServerData(true),syncServerData(true),syncServerData(true)]);
        return {count:state.health.length,unique:new Set(state.health.map(record=>record.id)).size};
    }''')
    assert snapshot['count']==snapshot['unique'] and snapshot['unique']>0, snapshot
    for width in (320,375,812,1023):
        page.set_viewport_size({'width':width,'height':812})
        page.evaluate("show('pets')")
        links=page.locator('.nav a:visible')
        assert links.count()==5
        for link in links.all():
            rect=link.bounding_box(); assert rect['width']>=44 and rect['height']>=44
            assert rect['y']+rect['height']<=812
        pets_link=page.locator('.nav .mobile-pets')
        pets_link.hover()
        expect(pets_link).to_have_css('background-color','rgba(0, 0, 0, 0)')
        colors = page.evaluate('''() => {
            const resolve = variable => {
                const probe = document.createElement('span');
                probe.style.cssText = 'transition:none;color:var(' + variable + ')';
                document.body.append(probe);
                const color = getComputedStyle(probe).color;
                probe.remove();
                return color;
            };
            return {text:resolve('--accent-dark'), icon:resolve('--surface')};
        }''')
        expect(pets_link.locator('.nav-label')).to_have_css('color',colors['text'])
        expect(pets_link.locator('svg:not(.guest-lock-icon)')).to_have_css('color',colors['icon'])
        circle=pets_link.locator('svg:not(.guest-lock-icon)').bounding_box()
        assert abs(circle['x']+circle['width']/2-width/2)<2
        page.screenshot(path=f'/tmp/petcare-menu-audit-{width}.png')
    page.set_viewport_size({'width':375,'height':812})
    for name in ('Здоровье','Питание','Уход и события','Друзья'):
        page.get_by_role('link',name=name,exact=True).click()
        expect(page.locator('section.active h1')).to_be_focused()
        assert not page.evaluate('document.documentElement.scrollWidth > innerWidth')
    page.evaluate("show('profile')")
    expect(page.locator('#profile.active')).to_be_visible()
    page.get_by_role('link',name='Здоровье',exact=True).click()
    expect(page.locator('#health-pet-form')).to_have_count(0)
    page.evaluate("show('pets')")
    page.locator('#pet-cards [data-open-pet]').first.click()
    page.locator('#edit-pet').click()
    original_name=page.evaluate('pet().name')
    field=page.locator('#editor [name=name]')
    field.fill('Несохранённое имя')
    page.once('dialog',lambda d:d.dismiss())
    page.locator('#close-editor').click()
    expect(field).to_have_value('Несохранённое имя')
    page.route('**/api/v1/pets/*',lambda route:route.fulfill(status=500,json={'detail':'Тестовая ошибка сохранения'}) if route.request.method=='PUT' else route.continue_())
    page.locator('#editor-form [type=submit]').click()
    expect(page.locator('#editor-error')).to_contain_text('ошибка сохранения')
    assert page.evaluate('pet().name')==original_name
    expect(field).to_have_value('Несохранённое имя')
    page.once('dialog',lambda d:d.accept())
    page.locator('#close-editor').click()
    expect(page.locator('#editor')).to_be_hidden()
    page.get_by_role('link',name='Здоровье',exact=True).click()
    page.evaluate('syncServerData(true)')  # Drain recovery refresh before opening record actions.
    before=page.locator('[data-del-health]').count()
    page.locator('#health-records .record-actions summary').first.click()
    page.evaluate('syncServerData(true)')  # Background refresh must preserve the open action menu.
    expect(page.locator('[data-del-health]').first).to_be_visible()
    page.once('dialog',lambda d:d.dismiss())
    page.locator('[data-del-health]').first.click()
    assert page.locator('[data-del-health]').count()==before
    page.route('**/api/v1/health-records/*',lambda route:route.fulfill(status=500,json={'detail':'Тестовая ошибка удаления'}))
    if not page.locator('[data-del-health]').first.is_visible():
        page.locator('#health-records .record-actions summary').first.click()
    page.once('dialog',lambda d:d.accept())
    page.locator('[data-del-health]').first.click()
    expect(page.locator('#toast')).to_contain_text('Не удалось удалить')
    assert page.locator('[data-del-health]').count()==before
    page.evaluate("Object.defineProperty(navigator,'clipboard',{value:{writeText:()=>Promise.reject(new Error('denied'))},configurable:true});copyPetCode('TEST-CODE')")
    expect(page.locator('#toast')).to_contain_text('Не удалось скопировать')
    page.evaluate("pet().name='Очень длинное имя '.repeat(20);pet().breed='Длиннаяпорода'.repeat(30);show('pets')")
    assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
    assert not errors, errors
    context.close()
    # Authentication errors should stay in the form and receive focus.
    context=browser.new_context(locale='ru-RU')
    page=context.new_page();page.goto(BASE);page.wait_for_load_state('networkidle')
    expect(page.locator('#guest-preview')).to_be_visible()
    expect(page.locator('.section:visible')).to_have_count(0)
    expect(page.locator('.guest-card .guest-lock-icon')).to_have_count(5)
    demo_requests = []
    page.on('request', lambda request: demo_requests.append(request.url) if '/auth/demo-login/' in request.url else None)
    expect(page.locator('.guest-example-label')).to_have_text('Пример')
    page.locator('#guest-create-account').focus()
    assert page.locator('#guest-create-account').evaluate("(button) => getComputedStyle(button).outlineStyle !== 'none'")
    page.keyboard.press('Enter')
    expect(page.locator('#auth-dialog-title')).to_have_text('Регистрация в PetCare')
    page.get_by_role('button', name='Посмотреть возможности').click()
    expect(page.locator('#guest-preview')).to_be_visible()
    page.locator('#guest-sign-in').click()
    expect(page.locator('#auth-dialog-title')).to_have_text('Вход в PetCare')
    page.locator('#close-auth-dialog').click()
    assert not demo_requests and page.evaluate("localStorage.getItem('petcare_jwt')") is None
    page.locator('.nav [data-page=health]').click()
    pending=[]
    page.route('**/api/v1/auth/login',lambda route:pending.append(route))
    page.locator('#auth-email').fill('user@example.com');page.locator('#auth-password').fill('wrong-password')
    page.locator('#auth-submit-btn').click()
    expect(page.locator('#tab-login')).to_be_disabled()
    expect(page.locator('#tab-register')).to_be_disabled()
    expect(page.locator('#auth-submit-btn')).to_have_text('Подождите…')
    expect(page.locator('#auth-form')).to_have_attribute('aria-busy', 'true')
    pending[0].fulfill(status=401,json={'detail':'Проверьте логин и пароль'})
    expect(page.locator('#auth-error')).to_be_focused()
    expect(page.locator('#auth-submit-btn')).to_be_enabled()
    expect(page.locator('#auth-form')).not_to_have_attribute('aria-busy', 'true')
    expect(page.locator('#auth-email')).to_have_value('user@example.com')
    print('Usability audit regression checks passed')
    context.close()

    # Browser locale applies until a visitor explicitly chooses a language.
    with browser.new_context(locale='en-GB', viewport={'width': 375, 'height': 812}) as context:
        page = context.new_page()
        page.goto(BASE)
        expect(page.locator('html')).to_have_attribute('lang', 'en')
        expect(page.locator('#guest-preview h1')).to_have_text('Your pet’s health and care in one place')
        expect(page.locator('.guest-example-label')).to_have_text('Example')
        assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
        picker = page.locator('#guest-preview .language-picker select')
        picker.select_option('ru')
        expect(page.locator('html')).to_have_attribute('lang', 'ru')
        page.reload()
        expect(picker).to_have_value('ru')
        picker.select_option('auto')
        expect(page.locator('html')).to_have_attribute('lang', 'en')
        page.wait_for_function('navigator.serviceWorker.controller !== null')
        context.set_offline(True)
        page.reload()
        expect(page.get_by_role('heading', name='You’re offline')).to_be_visible()
    browser.close()
