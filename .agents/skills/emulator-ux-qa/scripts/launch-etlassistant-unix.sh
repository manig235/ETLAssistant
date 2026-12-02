#!/usr/bin/env bash
set -euo pipefail

fail() {
    printf '%s\n' "$*" >&2
    exit 1
}

case "$(uname -s)" in
    Linux)
        if [[ -z "${DISPLAY:-}" && -z "${WAYLAND_DISPLAY:-}" ]]; then
            fail 'Open a Linux desktop session or run this script with xvfb-run -a.'
        fi
        ;;
    Darwin) ;;
    *) fail 'Use this launcher on Linux or macOS.' ;;
esac

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)"
app_dir="$repo_root/desktop/ui"
backend_lib="$repo_root/desktop/build/windows-stage/lib"
[[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" ]] ||
    fail 'Set JAVA_HOME to the host JDK 17 directory.'
java_home="$(cd "$JAVA_HOME" && pwd)"
command -v npm >/dev/null || fail 'Install Node.js and npm for this host.'
[[ -x "$app_dir/node_modules/.bin/electron" && -f "$app_dir/dist/index.html" ]] ||
    fail 'Run npm --prefix desktop/ui ci and npm --prefix desktop/ui run build.'
[[ -d "$backend_lib" ]] || fail 'Run ./gradlew -p desktop stageWindows.'

qa_root="$(mktemp -d "${TMPDIR:-/tmp}/youngmini-ux-qa.XXXXXXXX")"
mkdir "$qa_root/runtime" "$qa_root/data"
ln -s "$java_home" "$qa_root/runtime/jre"
ln -s "$backend_lib" "$qa_root/runtime/lib"
export YOUNGMIN_DESKTOP_HOME="$qa_root/runtime"
export YOUNGMIN_DATA_HOME="$qa_root/data"
printf 'QA data: %s\n' "$YOUNGMIN_DATA_HOME"
exec npm --prefix "$app_dir" start
