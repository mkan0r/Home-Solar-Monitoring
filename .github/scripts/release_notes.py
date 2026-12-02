"""Reads CHANGELOG.md for the build workflow.

  release_notes.py list           -> every version in the changelog, newest first
  release_notes.py notes 1.0.3    -> the notes for one version (Markdown)
"""
import re
import sys

HEADING = re.compile(r"^## (\d+\.\d+\.\d+)\b.*$", re.M)


def sections(text):
    marks = list(HEADING.finditer(text))
    for i, m in enumerate(marks):
        end = marks[i + 1].start() if i + 1 < len(marks) else len(text)
        yield m.group(1), text[m.end():end].strip()


def main():
    text = open("CHANGELOG.md", encoding="utf-8").read()
    if len(sys.argv) >= 2 and sys.argv[1] == "list":
        for version, _ in sections(text):
            print(version)
        return
    if len(sys.argv) >= 3 and sys.argv[1] == "notes":
        for version, body in sections(text):
            if version == sys.argv[2]:
                print(body)
                print()
                print("**Install:** open this page on your phone and tap **SolarHub.apk** below. "
                      "It installs over the previous version and keeps your settings.")
                return
        print("Solar Hub " + sys.argv[2])
        return
    sys.exit("usage: release_notes.py list | notes <version>")


if __name__ == "__main__":
    main()
