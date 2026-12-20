#!/bin/sh
# Compatibility entry point for the Compose desktop build.
exec "$(dirname "$0")/../scripts/package-trial.sh" --cmp "$@"
