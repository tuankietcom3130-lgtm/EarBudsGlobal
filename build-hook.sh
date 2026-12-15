#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
destination="$(realpath -m "$1")"
cache="$(dirname "$destination")/deps"
mkdir -p "$cache"

fetch() {
    local name="$1" url="$2"
    if [[ ! -s "$cache/$name" ]]; then
        curl -fsSL --retry 3 "$url" -o "$cache/$name.part"
        mv "$cache/$name.part" "$cache/$name"
    fi
}

maven=https://repo.maven.apache.org/maven2
fetch android.jar "$maven/org/robolectric/android-all/14-robolectric-10818077/android-all-14-robolectric-10818077.jar"
fetch ecj.jar "$maven/org/eclipse/jdt/ecj/3.38.0/ecj-3.38.0.jar"
fetch libxposed.aar "$maven/io/github/libxposed/api/102.0.0/api-102.0.0.aar"

work="$(mktemp -d)"
trap 'rm -r "$work"' EXIT
mkdir "$work/classes" "$work/tests"
unzip -p "$cache/libxposed.aar" classes.jar > "$work/libxposed.jar"
python3 - "$cache/android.jar" "$work/platform.jar" <<'PY'
import sys
from zipfile import ZipFile
with ZipFile(sys.argv[1]) as source, ZipFile(sys.argv[2], "w") as target:
    for name in source.namelist():
        if name.endswith(".class") and name.startswith(("android/", "com/android/", "dalvik/", "libcore/")):
            target.writestr(name, source.read(name))
PY

find src -name '*.java' > "$work/sources"
java -jar "$cache/ecj.jar" -8 -proc:none -encoding UTF-8 \
    -cp "$work/platform.jar:$cache/android.jar:$work/libxposed.jar" \
    -d "$work/classes" @"$work/sources"
java -jar "$cache/ecj.jar" -17 -proc:none -cp "$work/classes" -d "$work/tests" \
    tests/io/github/dalibuds/ProtocolCheck.java
java -cp "$work/tests:$work/classes:$work/platform.jar" io.github.dalibuds.ProtocolCheck \
    tests/budslink-auth-vectors.txt
(cd "$work/classes" && zip -q -r "$destination" io)
