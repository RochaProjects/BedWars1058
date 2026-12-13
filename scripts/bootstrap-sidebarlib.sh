#!/usr/bin/env bash
set -euo pipefail

readonly sidebarlib_commit="78805df8e9d49db3679e05d9e77a8bb57644ff14"
readonly source_dir="$(mktemp -d "${TMPDIR:-/tmp}/bedwars-sidebarlib.XXXXXX")/SidebarLib"

git clone --quiet https://github.com/andrei1058/SidebarLib.git "$source_dir"
git -C "$source_dir" checkout --quiet --detach "$sidebarlib_commit"

if [[ "$(git -C "$source_dir" rev-parse HEAD)" != "$sidebarlib_commit" ]]; then
    echo "SidebarLib checkout does not match the pinned commit" >&2
    exit 1
fi

python3 - "$source_dir" <<'PY'
from pathlib import Path
import sys

source = Path(sys.argv[1])
for pom in source.rglob("pom.xml"):
    contents = pom.read_text(encoding="utf-8")
    contents = contents.replace("23.12.1-SNAPSHOT", "24.2")
    # PlaceholderAPI no longer serves the old version referenced by this tag.
    contents = contents.replace("<version>2.11.3</version>", "<version>2.11.6</version>")
    pom.write_text(contents, encoding="utf-8")
PY

cd "$source_dir"
MAVEN_OPTS="${MAVEN_OPTS:--Xmx768m -XX:ActiveProcessorCount=2}" mvn -DskipTests install

cat <<'EOF'
SidebarLib 24.2 modules are installed in the local Maven repository.
You can now run `mvn -DskipTests package` from the BedWars1058 checkout.
EOF
