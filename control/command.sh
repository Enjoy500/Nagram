#!/usr/bin/env bash
# Deploy premium-emoji + developer panel to @Gimajiwbot (approved by Ahmed 2026-12-15).
# Downloads the new webhook.js, verifies checksum, backs up the live copy,
# syntax-checks, installs, restarts ONLY the bot runner (streamer untouched),
# and reports to the owner on Telegram. Rolls back on any failure.
set -u
URL="https://muse.ai/files/1538404852686696/1165666186199166/h5tqafww8yd09ojxeruslm78/webhook.js"
SHA="0ae62af218e036a25784f1c0d0c47f5f51163c17e5cacaccaa94b7ab634e67d9"
OWNER_CHAT="5909856243"
LOG="$HOME/gimajiw-deploy.log"
exec >>"$LOG" 2>&1
echo "=== deploy $(date -Is) ==="

notify() {
  local token=""
  for envf in "$HOME/gimajiw/bot.env" "$HOME/gimajiw-streamer/bot.env"; do
    if [ -f "$envf" ]; then
      token=$(grep -Eo '[0-9]{8,}:[A-Za-z0-9_-]{30,}' "$envf" | head -1)
      [ -n "$token" ] && break
    fi
  done
  if [ -n "$token" ]; then
    curl -s -m 20 "https://api.telegram.org/bot${token}/sendMessage" \
      --data-urlencode "chat_id=${OWNER_CHAT}" \
      --data-urlencode "text=$1" >/dev/null || true
  fi
}

# Locate the live webhook.js (prefer ~/gimajiw)
TARGET=""
for cand in "$HOME/gimajiw/miniapp/netlify/functions/webhook.js" \
            "$HOME/gimajiw/webhook.js" \
            "$HOME/gimajiw/local-bot/../miniapp/netlify/functions/webhook.js"; do
  if [ -f "$cand" ]; then TARGET=$(readlink -f "$cand"); break; fi
done
if [ -z "$TARGET" ]; then
  TARGET=$(find "$HOME/gimajiw" "$HOME/gimajiw-streamer" -maxdepth 6 -name webhook.js 2>/dev/null | head -1)
fi
if [ -z "$TARGET" ]; then
  echo "FAIL: webhook.js not found"
  notify "⚠️ النشر وقف: ما لقيت ملف البوت على السيرفر، ما تغيّر شيء."
  exit 1
fi
echo "target: $TARGET"

TMP=$(mktemp -d)
if ! curl -fsSL -m 120 -o "$TMP/webhook.js" "$URL"; then
  echo "FAIL: download"
  notify "⚠️ النشر وقف: فشل تنزيل النسخة الجديدة، البوت على نسخته القديمة."
  exit 1
fi
echo "$SHA  $TMP/webhook.js" | sha256sum -c - || {
  echo "FAIL: checksum"
  notify "⚠️ النشر وقف: بصمة الملف ما طابقت، ما تغيّر شيء."
  exit 1
}
grep -q "dev:home" "$TMP/webhook.js" && grep -q "icon_custom_emoji_id" "$TMP/webhook.js" || {
  echo "FAIL: markers missing"; exit 1; }

NODE=$(command -v node || ls "$HOME"/.nvm/versions/node/*/bin/node 2>/dev/null | tail -1)
if [ -n "$NODE" ]; then
  "$NODE" --check "$TMP/webhook.js" || {
    echo "FAIL: syntax"
    notify "⚠️ النشر وقف: النسخة الجديدة فيها خطأ صياغة، البوت على نسخته القديمة."
    exit 1
  }
fi

BACKUP="${TARGET}.bak-$(date +%Y%m%d-%H%M%S)"
cp -a "$TARGET" "$BACKUP"
echo "backup: $BACKUP"
cp "$TMP/webhook.js" "$TARGET"
echo "installed"

# Restart only the bot runner process (cmdline contains runner.js), never streamer.py.
# Relaunch with the exact argv/cwd/environment it had, so its token/config survive.
BOT_PIDS=$(pgrep -f "runner\.js" || true)
echo "bot pids: ${BOT_PIDS:-none}"
RESTARTED=0
for pid in $BOT_PIDS; do
  python3 - "$pid" "$TMP/launch-$pid.json" <<'PYEOF'
import json, sys
pid, out = sys.argv[1], sys.argv[2]
argv = open(f'/proc/{pid}/cmdline','rb').read().split(b'\0')
argv = [a.decode() for a in argv if a]
env = {}
for kv in open(f'/proc/{pid}/environ','rb').read().split(b'\0'):
    if b'=' in kv:
        k, v = kv.split(b'=', 1)
        env[k.decode()] = v.decode()
import os
json.dump({'argv': argv, 'env': env, 'cwd': os.readlink(f'/proc/{pid}/cwd')}, open(out, 'w'))
print('captured launch for pid', pid, 'argv0=', argv[0] if argv else '?')
PYEOF
  kill "$pid" 2>/dev/null || true
  sleep 2
  python3 - "$TMP/launch-$pid.json" <<'PYEOF'
import json, subprocess, sys
d = json.load(open(sys.argv[1]))
log = open(d['cwd'] + '/runner.log', 'ab')
subprocess.Popen(d['argv'], cwd=d['cwd'], env=d['env'],
                 stdout=log, stderr=log, stdin=subprocess.DEVNULL,
                 start_new_session=True)
print('relaunched', d['argv'])
PYEOF
  RESTARTED=1
done
sleep 5
NEW_PIDS=$(pgrep -f "runner\.js" || true)
echo "bot pids after: ${NEW_PIDS:-none}"
STREAMER=$(pgrep -f "streamer\.py" || true)
echo "streamer pids: ${STREAMER:-none}"

if [ -z "$NEW_PIDS" ]; then
  echo "FAIL: bot not running, rolling back"
  cp -a "$BACKUP" "$TARGET"
  for pid in $BOT_PIDS; do
    [ -f "$TMP/launch-$pid.json" ] && python3 - "$TMP/launch-$pid.json" <<'PYEOF'
import json, subprocess, sys
d = json.load(open(sys.argv[1]))
log = open(d['cwd'] + '/runner.log', 'ab')
subprocess.Popen(d['argv'], cwd=d['cwd'], env=d['env'],
                 stdout=log, stderr=log, stdin=subprocess.DEVNULL,
                 start_new_session=True)
PYEOF
  done
  notify "⚠️ البوت ما اشتغل بعد النشر، رجّعت النسخة القديمة من النسخة الاحتياطية. كلّم Muse."
  exit 1
fi

notify "✅ تم نشر صفحة المطور والإيموجي المميز على @Gimajiwbot.
افتح البوت واكتب /start وتلقى زر 👑 صفحة المطور، أو اكتب: المطور"
echo "OK deploy done restarted=$RESTARTED"
