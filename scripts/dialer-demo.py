"""Prepare only the demo build type's page overlays. Run from apps/phone/android."""
from pathlib import Path
from sys import argv
from zipfile import ZipFile

assets = Path('app/src/dialer/androidTest/assets')
web = Path('app/src/main/assets/web')
output = Path('app/build/demoPages/web')
markers = [b'window.offlineDemo', b'picture-session', b'Amber Kite', b'Indigo Comet']


def prepare():
    # The demo uses the installed pages with synthetic responses before hydration.
    script = (assets / 'company.js').read_text().replace('MEMBER', 'member')
    script += '\n' + (assets / 'pictures.js').read_text()
    script += """
window.offlineDemo = true;
new MutationObserver(() => {
  for (const id of ['company-login','company-password','own-password']) {
    const input = document.getElementById(id);
    if (!input || input.dataset.filled) continue;
    input.dataset.filled = 'yes';
    if (!input.value) input.value = id === 'company-login' ? 'seller' : crypto.randomUUID();
  }
}).observe(document, { childList: true, subtree: true });
"""
    assert '</script' not in script.lower()
    assert not output.exists()
    for page in web.rglob('*.html'):
        html = page.read_text()
        if '<head>' not in html:
            continue
        target = output / page.relative_to(web)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(html.replace('<head>', '<head><script>' + script + '</script>', 1))
    for route in ['dashboard', 'leads', 'settings']:
        assert (output / route / 'index.html').is_file() or (output / (route + '.html')).is_file(), route


def verify():
    for path, demo in [('../proof/app-play-release.aab', False), ('../proof/universal.apk', False),
                       ('../device/demo.apk', True)]:
        with ZipFile(path) as z:
            found = set()
            for name in z.namelist():
                data = z.read(name)
                found.update(m for m in markers if m in data)
                if not demo:
                    assert not name.endswith(('/company.js', '/pictures.js', '/matrix.js'))
            assert found == (set(markers) if demo else set()), path
            print(path, 'fixture markers', len(found))


if __name__ == '__main__':
    {'prepare': prepare, 'verify': verify}[argv[1]]()
