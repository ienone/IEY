#!/bin/sh
# Build a relocatable AppCDS archive using the exact runtime and jars we ship.
set -eu
export LC_ALL=C
bundle=$1
jdk=$2
profile=$3
runtime="$bundle/Contents/runtime/Contents/Home"
work=$(mktemp -d /private/tmp/iey-cds.XXXXXXXX)
trap 'rm -rf "$work"' EXIT
cd "$bundle/Contents/app"

# jlink strips the java command. Give the matching JDK launcher access to
# the linked modules without adding an executable to the signed runtime.
mkdir "$work/bin"
cp "$jdk/bin/java" "$work/bin/"
ln -s "$runtime/lib" "$runtime/conf" "$work/"
sed -n 's|^app.classpath=\$APPDIR/||p' IEY.cfg > "$work/jars"
classpath=$(paste -sd: "$work/jars")
test -n "$classpath"

# Refresh the profile from -XX:DumpLoadedClassList after exercising home,
# playlists and the player. Keep only field one of id: rows present in this
# build. Generated lambdas and classes removed by upgrades are not inputs.
"$jdk/bin/jimage" list "$runtime/lib/modules" > "$work/files"
while IFS= read -r jar; do
    unzip -Z1 "$jar" >> "$work/files"
    # JDK 21 can skip every jar when the dump directory needs URL escaping.
    # Preserve the timestamps checked by HotSpot when opening the archive.
    cp -p "$jar" "$work/"
done < "$work/jars"
awk 'NR == FNR { if (sub(/\.class$/, "", $1)) available[$1] = 1; next }
     $1 in available { print $1 }' "$work/files" "$profile" > "$work/classes"
grep -qx studio/iey/MainKt "$work/classes"

# On Apple Silicon, relocating every pointer dirties even read-only pages.
# Prefer the recorded address and allow HotSpot to relocate if it is busy.
(
    cd "$work"
    bin/java -XX:+UseSerialGC -Xms32m -Xmx384m -Xshare:dump \
        -XX:SharedBaseAddress=0x8000000000 -XX:SharedClassListFile=classes \
        -XX:SharedArchiveFile=iey.jsa -cp "$classpath"
)
mv -f "$work/iey.jsa" .
sed -i '' 's|^app.classpath=\$APPDIR/|app.classpath=|' IEY.cfg
cat >> IEY.cfg <<'EOF'
java-options=-agentpath:$APPDIR/resources/libiey_ffi.dylib=$APPDIR
java-options=-XX:+UnlockDiagnosticVMOptions
java-options=-XX:ArchiveRelocationMode=0
java-options=-XX:-UnlockDiagnosticVMOptions
java-options=-XX:SharedArchiveFile=$APPDIR/iey.jsa
EOF

# Probe from outside the bundle so missing directory setup fails the build.
cd /
JAVA_TOOL_OPTIONS="-Xshare:on -XX:+PrintSharedArchiveAndExit" \
    "$bundle/Contents/MacOS/IEY" > "$work/check"
grep -Fq 'studio.iey.MainKt app_loader' "$work/check"
grep -qx 'archive is valid' "$work/check"
