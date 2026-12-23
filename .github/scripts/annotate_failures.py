"""Turns Gradle compile errors and failed JUnit tests into GitHub annotations, so failures are readable on the run page."""
import pathlib
import re
import sys
import xml.etree.ElementTree as ET


def annotate(title: str, text: str) -> None:
    body = text.strip()[:1500].replace("%", "%25").replace("\r", "").replace("\n", "%0A")
    print(f"::error title={title.replace(',', ' ').replace(':', ' ')[:150]}::{body}")


log = pathlib.Path(sys.argv[1])
if log.exists():
    text = log.read_text(errors="replace")
    errors = [line for line in text.splitlines() if re.match(r"(e: |error: |.*: error: )", line)]
    if errors:
        annotate("Compilation failed", "\n".join(errors[:15]))
    went_wrong = re.search(r"\* What went wrong:\n(.*?)\n\* Try:", text, re.S)
    if went_wrong:
        annotate("Gradle", went_wrong.group(1))

shown = 0
for report in sorted(pathlib.Path("app/build/test-results").rglob("*.xml")):
    for case in ET.parse(report).getroot().iter("testcase"):
        for failure in case.findall("failure") + case.findall("error"):
            if shown < 6:
                annotate(f"{case.get('classname')} {case.get('name')}", failure.text or "")
            shown += 1
if shown > 6:
    annotate("More failures", f"{shown - 6} further test failures are in the uploaded report")
