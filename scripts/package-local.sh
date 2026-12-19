#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

MODE="${1:-}"
mvn -q -DskipTests package

DIST="$ROOT/dist/deepseek-harness-java-local"
rm -rf "$DIST"
mkdir -p "$DIST/plugins" "$DIST/skills" "$DIST/scripts"

cp deepseek-harness-java-app/target/deepseek-harness-java-app.jar "$DIST/app.jar"
cp -R skills/. "$DIST/skills/" 2>/dev/null || true
cp scripts/mcp-demo-server.py "$DIST/scripts/"
cp plugins/sample-tools-plugin/target/sample-tools-plugin-*.jar "$DIST/plugins/" 2>/dev/null || true

cat > "$DIST/start.sh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$DIR"
exec java -jar "$DIR/app.jar" --spring.profiles.active="${SPRING_PROFILES_ACTIVE:-standalone}" "$@"
EOF
chmod +x "$DIST/start.sh"

if [[ "$MODE" == "--zip" ]]; then
  (cd "$ROOT/dist" && rm -f deepseek-harness-java-local.zip && zip -qr deepseek-harness-java-local.zip deepseek-harness-java-local)
  echo "已生成: $ROOT/dist/deepseek-harness-java-local.zip"
else
  echo "已生成本地包: $DIST"
fi
