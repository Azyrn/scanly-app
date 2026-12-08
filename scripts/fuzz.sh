#!/usr/bin/env bash
# Coverage-guided fuzzing of the app's input parsers (app/src/test/.../fuzz/FuzzTargets.kt) with the
# standalone Jazzer, so nothing is added to the Gradle build.
#
#   scripts/fuzz.sh [SECONDS_PER_TARGET] [TARGET...]     default 180 s, every target
#
# Corpora persist in build/fuzz/<target>/corpus (later runs start where earlier ones stopped);
# a finding is written to build/fuzz/<target>/ as crash-*/timeout-*/oom-* and makes the exit code 1.
# Jazzer runs inside scanly-build.slice like Gradle, FUZZ_JOBS (default 2) targets at a time.
set -euo pipefail
cd "$(dirname "$0")/.."
JAZZER_VERSION=v0.30.0
JAZZER="$HOME/.cache/jazzer/$JAZZER_VERSION/jazzer"
if [ ! -x "$JAZZER" ]; then
  mkdir -p "$(dirname "$JAZZER")"
  curl -fsSL "https://github.com/CodeIntelligenceTesting/jazzer/releases/download/$JAZZER_VERSION/jazzer-linux-x86-64.tar.gz" \
    | tar xz -C "$(dirname "$JAZZER")"
fi

# The test classes target Java 21 (gradle-daemon-jvm.properties); Jazzer runs on JAVA_HOME.
if [ -z "${JAVA_HOME:-}" ] || ! "$JAVA_HOME/bin/java" -version 2>&1 | grep -qE 'version "(2[1-9]|[3-9][0-9])'; then
  JAVA_HOME="$(ls -d /usr/lib/jvm/java-21-* 2>/dev/null | head -1)"
fi
export JAVA_HOME

secs="${1:-180}"; shift || true
targets=("$@")
[ ${#targets[@]} -gt 0 ] || targets=(MarkdownFuzz PageRangesFuzz GlyphFontFuzz ListLabelFuzz SafeUnzipFuzz MhtmlFuzz)

out=build/fuzz
mkdir -p "$out"
init="$(mktemp)"; trap 'rm -f "$init"' EXIT
cat > "$init" <<'EOF'
allprojects { p -> if (p.path == ':app') p.afterEvaluate {
  p.tasks.register('fuzzClasspath') {
    def test = p.tasks.named('testDebugUnitTest').get()
    dependsOn test.classpath
    def file = new File(System.getProperty('fuzz.cp'))
    doLast { file.text = test.classpath.asPath }
  }
}}
EOF
scripts/gw -q --no-configuration-cache -I "$init" -Dfuzz.cp="$PWD/$out/classpath.txt" :app:fuzzClasspath
cp="$(cat "$out/classpath.txt")"

seed() {
  local dir; dir="$(realpath "$1")/corpus"; mkdir -p "$dir"
  [ -n "$(ls -A "$dir")" ] && return
  case "$2" in
    MarkdownFuzz) printf '# T\n\n- a\n- **b** `c`\n\n| x | y |\n|---|---|\n| 1 | 2 |\n\n```kt\nx\n```\n' > "$dir/md" ;;
    PageRangesFuzz) printf '\x00\x101-3, 5, 7-' > "$dir/r" ;;
    ListLabelFuzz) printf '1.a)iv.' > "$dir/l" ;;
    GlyphFontFuzz) find /usr/share/fonts -name '*.ttf' -size -200k 2>/dev/null | head -3 | while read -r f; do cp "$f" "$dir/"; done ;;
    SafeUnzipFuzz) (cd "$(mktemp -d)" && mkdir -p a && echo hi > a/index.html && python3 - "$dir" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1] + '/ok.zip', 'w') as z: z.write('a/index.html')
with zipfile.ZipFile(sys.argv[1] + '/slip.zip', 'w') as z: z.writestr('../../evil.txt', 'x'); z.writestr('/abs.txt', 'x')
PY
    ) ;;
    MhtmlFuzz) printf 'MIME-Version: 1.0\r\nContent-Type: multipart/related; boundary="b"; type="text/html"\r\n\r\n--b\r\nContent-Type: text/html\r\nContent-Location: file:///../x.html\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n<p>hi=3D</p>\r\n--b\r\nContent-Type: image/png\r\nContent-Transfer-Encoding: base64\r\n\r\niVBORw0K\r\n--b--\r\n' > "$dir/m.mht" ;;
  esac
}

run() {
  local t="$1" dir="$out/$1"
  mkdir -p "$dir"; seed "$dir" "$t"
  systemd-run --user --scope --quiet --slice=scanly-build.slice -- nice -n 10 \
    "$JAZZER" --cp="$cp" --target_class="com.skeler.scanely.fuzz.$t" \
    --instrumentation_includes='com.skeler.scanely.**' --keep_going=1 \
    --jvm_args='-Xmx1g:-Xss2m' -rss_limit_mb=2048 -timeout=10 -max_total_time="$secs" \
    --reproducer_path="$dir" -artifact_prefix="$dir/" "$dir/corpus" > "$dir/log.txt" 2>&1 || true
  local found; found="$(ls "$dir" | grep -cE '^(crash|timeout|oom|slow-unit)-' || true)"
  printf '%-15s execs=%-10s corpus=%-5s findings=%s\n' "$t" \
    "$(grep -oE '#[0-9]+' "$dir/log.txt" | tail -1 | tr -d '#')" "$(ls "$dir/corpus" | wc -l)" "$found"
}

export -f run seed; export cp secs out JAZZER
printf '%s\n' "${targets[@]}" | xargs -P "${FUZZ_JOBS:-2}" -I{} bash -c 'run {}'
! ls "$out"/*/ 2>/dev/null | grep -qE '^(crash|timeout|oom)-'
