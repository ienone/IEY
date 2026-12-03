"""Extract IEY rules from ART text dumps. Discard dex-specific inline caches and generated R8 names."""
import re
import sys
from pathlib import Path

rules = {}
for file in sys.argv[1:]:
    for line in Path(file).read_text().splitlines():
        match = re.fullmatch(r"([HSP]*)(Lstudio/iey/[^+]+)(?:\+.*)?", line)
        if not match:
            continue
        flags, signature = match.groups()
        if any(part in signature for part in ("ExternalSynthetic", "$r8$", "$$Lambda$", "$-CC")):
            continue
        rules.setdefault(signature, set()).update(flags)
for required in ("MainActivity;->onCreate(", "PlayerKt;->StageControls(", "ShellKt;->IeyApp("):
    if not any(required in rule for rule in rules):
        raise SystemExit(f"Missing measured path {required}. Use the unminified profile build.")
output = Path(__file__).resolve().parents[2] / "app/composeApp/src/androidMain/baselineProfiles/baseline-prof.txt"
output.write_text("".join("".join(c for c in "HSP" if c in flags) + signature + "\n"
                          for signature, flags in sorted(rules.items())))
print(f"{len(rules)} rules in {output}")
