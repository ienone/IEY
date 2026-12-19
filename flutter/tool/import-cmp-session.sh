#!/bin/sh
# Explicit, one-time local migration. Never put the session in an argument or log.
set -eu
umask 077
src="$HOME/Library/Application Support/studio.iey/account"
container="$HOME/Library/Containers/studio.iey.music.flutter/Data"
dest="$container/Library/Application Support/studio.iey.music.flutter"
test -d "$container" || { echo "请先启动一次 IEY Flutter" >&2; exit 1; }
test "$(stat -f '%Su:%Sp' "$src")" = "$(id -un):drwx------"
test "$(stat -f '%Su:%Sp' "$src/session")" = "$(id -un):-rw-------"
test -s "$src/session"
mkdir -p "$dest"
test "$(stat -f '%Su:%Sp' "$dest")" = "$(id -un):drwx------"
if test -e "$dest/session" || test -L "$dest/session"; then
  echo "IEY Flutter 已有登录信息，未覆盖" >&2
  exit 1
fi
temp=$(mktemp "$dest/.import.XXXXXXXX")
trap 'rm -f "$temp"' EXIT
cat "$src/session" > "$temp"
# A hard link publishes the completed file without replacing an existing login.
ln -h "$temp" "$dest/session"
echo "已导入本机 CMP 会话，请重启 IEY Flutter"
