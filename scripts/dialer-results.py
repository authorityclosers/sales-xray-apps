"""Evaluate every expected frame, including those absent after a stopped test."""
import json
import os
from pathlib import Path
import re
import struct
import sys

STEPS = """sign-in own calls leads lead dial return cancel repeat answer next saved follow-up
manual recorded back account signed-out alternate separate back-home before offline offline-dial
offline-return dismiss online dial disconnected dismiss portrait landscape upright sheet back-sheet
settings back-settings before-stop during restored dismissed""".split()
DIALER = {6, 9, 24, 28, 39}


def report(root):
    root.mkdir(parents=True, exist_ok=True)

    def read(name):
        path = root / name
        return path.read_text(errors='replace').strip() if path.is_file() else ''

    def passed(name):
        return bool(re.search(r'^OK \(1 test\)', read(name + '.txt'), re.M))

    results = []
    def row(name, ok, png='', issues=None):
        results.append(dict(step=name, passed=bool(ok), picture=png, issues=issues or []))

    if os.environ['PRIOR'] != '0':
        row('seed', passed('seed'))
        row('update', passed('verifyUpdate'))
        for name in ('00-pending', '00-resolved'):
            png = name + '.png'
            exists = (root / png).is_file()
            row(name, exists and passed('previous'), png if exists else '')
    requested = read('permissions.txt')
    installed = read('installed.txt')
    row('permissions', 'android.permission.INTERNET' in requested and 'versionName=1.0.219' in installed
        and not re.search(r'android.permission.(?:READ_CALL_LOG|WRITE_CALL_LOG|PROCESS_OUTGOING_CALLS|READ_PHONE_STATE|READ_MEDIA_AUDIO|RECORD_AUDIO|READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE|READ_SMS|WRITE_SMS|SEND_SMS|RECEIVE_SMS|RECEIVE_MMS|RECEIVE_WAP_PUSH|READ_CELL_BROADCASTS)', requested + installed))
    config = read('configuration.txt')
    row('device', all(k in config for k in ('api=' + os.environ['API'] + ' ', 'font=' + os.environ['FONT'] + ' ',
                                            'dpi=' + os.environ['DPI'] + ' ')))
    completed = read('completed.txt').splitlines()
    size = tuple(map(int, os.environ['SIZE'].split('x')))
    for number, action in enumerate(STEPS, 1):
        name = f'{number:02}-{action}'
        path = root / (name + '.png')
        issues = []
        if name not in completed:
            issues.append(['incomplete'])
        if not path.exists():
            issues.append(['missing'])
        else:
            with path.open('rb') as f:
                header = f.read(24)
            if (not header.startswith(b'\x89PNG\r\n\x1a\n') or len(header) < 24 or
                    struct.unpack('>II', header[16:]) != (size[::-1] if number == 32 else size)):
                issues.append(['dimensions'])
            if number not in DIALER:
                try:
                    frame = json.loads(read(name + '.json'))
                    issues.extend(frame['findings'])
                    if frame['dark'] != (os.environ['NIGHT'] == 'yes'):
                        issues.append(['theme'])
                except (KeyError, ValueError, TypeError):
                    issues.append(['metrics'])
        if number in (39, 40, 41) and read('stop.txt') != '1':
            issues.append(['stop'])
        row(name, not issues, path.name if path.exists() else '', issues)
    for part in ['journey', 'offlineBefore', 'offlineAfter', 'turn', 'settings', 'restore']:
        row(part, passed(part) and (part != 'restore' or read('stop.txt') == '1'))
    row('web', (root / 'web-errors.jsonl').exists() and completed and not read('web-errors.jsonl'))
    row('process', (root / 'crashes.txt').exists() and not read('crashes.txt'))
    if (root / 'device.txt').exists():
        row('demo', passed('device'))
    (root / 'results.json').write_text(json.dumps(results, indent=2))
    lines = ['| Step | Result | Picture | Checks |', '|---|---|---|---|']
    for result in results:
        state = 'PASS' if result['passed'] else 'FAIL'
        checks = ', '.join(sorted({issue[0] for issue in result['issues']}))
        lines.append(f"| {result['step']} | {state} | {result['picture']} | {checks} |")
    (root / 'results.md').write_text('\n'.join(lines) + '\n')
    return all(r['passed'] for r in results)


if __name__ == '__main__':
    sys.exit(0 if report(Path(sys.argv[1])) else 1)
