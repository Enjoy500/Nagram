cd ~/gimajiw
curl -fsL -o /tmp/feat7.tar.gz 'https://muse.ai/files/1538404852686696/1080218008462167/dhu6c9grgxh2ryn419q9bmjr/gimajiw-whisper3.tar.gz' || exit 91
tar -xzf /tmp/feat7.tar.gz || exit 92
python3 - <<'PY'
import pathlib
p=pathlib.Path("telegram-group-bot/local-bot/runner.js")
if p.exists():
    s=p.read_text()
    for u in ["inline_query","chosen_inline_result","pre_checkout_query"]:
        if u not in s:
            s=s.replace('"callback_query"', '"callback_query","%s"'%u,1)
    p.write_text(s)
PY
pkill -9 -f run-bot.sh; pkill -9 -f runner.js
bash watchdog.sh >/dev/null 2>&1 || true
exit 0
