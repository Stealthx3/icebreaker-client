#!/usr/bin/env bash
# Starts the packaged app with pipes of 4096, 8192 and 65536 bytes and checks that its main class
# runs each time. Linux hands out small pipes to a user whose programs hold very many of them.
# No screen; only this app's own pipes are made small. Java takes the home folder from the
# system account, not from $HOME, so user.home and the XDG folders are set as well.
#
# usage: scripts/desktop/check/start-pipe-test.sh [<folder with bin/icebreaker>]
set -euo pipefail
root="$(cd "$(dirname "$0")/../../.." && pwd)"
app="${1:-$root/build/flatpak/build-dir/files/lib/icebreaker}"
[ -x "$app/bin/icebreaker" ] || { echo "no packaged app in $app" >&2; exit 2; }
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cat > "$work/smallpipe.c" <<'C'
#define _GNU_SOURCE
#include <dlfcn.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>

int pipe(int fds[2]) {
    int (*real)(int[2]) = (int (*)(int[2]))dlsym(RTLD_NEXT, "pipe");
    int result = real(fds);
    if (result == 0) {
        int size = fcntl(fds[1], F_SETPIPE_SZ, atoi(getenv("START_PIPE_BYTES")));
        fprintf(stderr, "start-pipe-test: pipe of %d bytes\n", size);
    }
    return result;
}
C
cc -shared -fPIC -o "$work/smallpipe.so" "$work/smallpipe.c" -ldl
failed=0
for bytes in 4096 8192 65536; do
  for run in 1 2 3; do
    mkdir -p "$work/profile"
    status=0
    { env -i PATH="$PATH" LANG=C.UTF-8 HOME="$work/profile" XDG_RUNTIME_DIR="$work/profile" \
      XDG_DATA_HOME="$work/profile/data" XDG_CONFIG_HOME="$work/profile/config" \
      XDG_CACHE_HOME="$work/profile/cache" XDG_STATE_HOME="$work/profile/state" \
      JAVA_TOOL_OPTIONS="-Duser.home=$work/profile" \
      LD_PRELOAD="$work/smallpipe.so" START_PIPE_BYTES="$bytes" \
      timeout -k 5 60 "$app/bin/icebreaker" > "$work/log" 2>&1 || status=$?; } 2>/dev/null
    if grep -q "pipe of $bytes bytes" "$work/log" &&
      grep -q 'at com\.nendo\.argosy\.desktop\.MainKt\.main' "$work/log" &&
      [ -d "$work/profile/data/icebreaker" ]; then
      echo "ok   pipe $bytes, run $run"
    else
      echo "FAIL pipe $bytes, run $run: exit $status"
      tail -3 "$work/log"
      failed=1
    fi
    rm -rf "$work/profile"
  done
done
exit "$failed"
