"""Keep only the demo resources observed during a clean sign-in to sign-out."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED, ZIP_STORED
import hashlib
import sys
import zipfile
import zlib

source = Path('device/demo.apk')
proof = Path('compact')
prefix = 'assets/web/'


def prepare():
    with ZipFile(source) as apk:
        for entry in apk.namelist():
            if entry.startswith(prefix):
                target = Path('android/app/build/demoPages') / entry.removeprefix('assets/')
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(apk.read(entry))
    # Add logging only to the demo-only build's generated copy. The uploaded APK
    # below is made with the untouched DEX and manifest from the source APK.
    with Path('android/app/build.gradle').open('a') as build:
        build.write("""
if (demoRun && project.hasProperty('sxTrace')) {
    tasks.named('dialerShell').configure {
        doLast {
            def src = fileTree(shellDir).matching { include '**/BundledWeb.java' }.singleFile
            def line = 'String mime = BundledWebRules.mime(file);'
            assert src.text.count(line) == 1
            src.text = src.text.replace(line, 'android.util.Log.i("DemoFile", file); ' + line)
        }
    }
    tasks.register('packScreenDemo', Exec) {
        def cfg = android.signingConfigs.debug
        environment 'DEMO_STORE', cfg.storePassword
        environment 'DEMO_KEY', cfg.keyPassword
        commandLine System.getenv('DEMO_TOOL'), 'sign', '--ks', cfg.storeFile,
            '--ks-key-alias', cfg.keyAlias, '--ks-pass', 'env:DEMO_STORE', '--key-pass', 'env:DEMO_KEY',
            '--v1-signing-enabled', 'false', '--v2-signing-enabled', 'true',
            '--out', '../../compact/demo-small.apk', '../../aligned.apk'
    }
}
""")


def selected(apk):
    asked = set((proof / 'requested.txt').read_text().splitlines())
    assert 'dashboard/index.html' in asked and any(s.startswith('leads/') for s in asked)
    assert len(asked) >= 1 and '' not in asked
    keep = {prefix + s for s in asked | {'offline.html', 'sx-web.json'}}
    assert keep <= set(apk.namelist()), keep - set(apk.namelist())
    return keep | {n for n in apk.namelist() if not n.startswith(prefix)}


def pack():
    from zopfli.zlib import compress
    # Stronger lossless DEFLATE. Android code, resources and page bytes stay identical.
    class Deflater:
        def __init__(self):
            self.parts = []

        def compress(self, data):
            self.parts.append(data)
            return b''

        def flush(self):
            return compress(b''.join(self.parts), numiterations=15)[2:-4]

    original = zipfile._get_compressor
    zipfile._get_compressor = lambda method, level=None: Deflater() if method == ZIP_DEFLATED else original(method, level)
    with ZipFile(source) as apk, ZipFile('subset.apk', 'w') as output:
        keep = selected(apk)
        for info in apk.infolist():
            if info.filename not in keep:
                continue
            method = ZIP_STORED if info.compress_type == ZIP_STORED else ZIP_DEFLATED
            data = apk.read(info)
            if info.filename.endswith('.png') and len(zlib.compress(data, 9)) < len(data):
                method = ZIP_DEFLATED
            output.writestr(info.filename, data, compress_type=method)
    print('Unaligned bytes', Path('subset.apk').stat().st_size)


def verify():
    target = proof / 'demo-small.apk'
    with ZipFile(source) as apk, ZipFile(target) as small:
        keep = selected(apk)
        assert set(small.namelist()) == keep and len(keep) == len(small.namelist())
        for name in keep:
            assert small.read(name) == apk.read(name), name
        print('Retained byte-identical entries', len(keep))
        print('Omitted web entries', len(apk.namelist()) - len(keep))
        print('Bytes', target.stat().st_size)
        print('SHA256', hashlib.sha256(target.read_bytes()).hexdigest())


if __name__ == '__main__':
    {'prepare': prepare, 'pack': pack, 'verify': verify}[sys.argv[1]]()
