#!/usr/bin/env python3
"""The Google Group whose members may install a Play test build.

  play-testers.py TRACK GROUP            shows each track's groups and asks Play whether GROUP would be valid; saves nothing
  play-testers.py TRACK GROUP --apply    adds GROUP to TRACK (groups already there stay) and commits

Runs in play-testers.yml with the same keyless sign-in as play-upload.py. Tester groups are no app change, so the commit
never sends Play Console's other pending changes for review.
"""

import importlib.machinery
import importlib.util
import re
import sys
from pathlib import Path

TRACKS = ("internal", "alpha")
GROUP = re.compile(r"[a-z0-9._-]+@(authorityclosers\.com|googlegroups\.com)")


def play_upload():
    loader = importlib.machinery.SourceFileLoader("play_upload", str(Path(__file__).with_name("play-upload.py")))
    module = importlib.util.module_from_spec(importlib.util.spec_from_loader("play_upload", loader))
    loader.exec_module(module)
    return module


def with_group(groups: list[str], group: str) -> list[str]:
    """The track's groups plus this one, none lost and none twice."""
    return groups if group in groups else [*groups, group]


def main(argv: list[str]) -> int:
    if len(argv) not in (2, 3) or argv[0] not in TRACKS or not GROUP.fullmatch(argv[1]) or argv[2:] not in ([], ["--apply"]):
        print(__doc__)
        return 2
    from googleapiclient.discovery import build

    track, group, apply = argv[0], argv[1], len(argv) == 3
    play = play_upload()
    edits = build("androidpublisher", "v3", credentials=play.credentials(), cache_discovery=False).edits()
    edit = edits.insert(packageName=play.PACKAGE, body={}).execute()["id"]
    saved = False
    try:
        for name in TRACKS:
            found = edits.testers().get(packageName=play.PACKAGE, editId=edit, track=name).execute().get("googleGroups", [])
            print(f"{name}: {', '.join(found) or 'no Google Group'}")
            if name == track:
                groups = found
        body = {"googleGroups": with_group(groups, group)}
        now = edits.testers().update(packageName=play.PACKAGE, editId=edit, track=track, body=body).execute()
        print(f"{track} would have: {', '.join(now.get('googleGroups', []))}")
        if not apply:
            edits.validate(packageName=play.PACKAGE, editId=edit, changesNotSentForReview=True).execute()
            print("Play accepts it. Nothing was saved.")
            return 0
        edits.commit(packageName=play.PACKAGE, editId=edit, changesNotSentForReview=True).execute()
        saved = True
        print("saved; nothing was sent for review")
        return 0
    finally:
        if not saved:
            edits.delete(packageName=play.PACKAGE, editId=edit).execute()


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
