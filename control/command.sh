cd ~/gimajiw
python3 - <<'PY'
import json,pathlib
for f in ["telegram-live-streamer/streamer-state.json","telegram-group-bot/local-bot/data/bot-state__stream-status.json"]:
    try:
        d=json.load(open(f)); print(f, {k:d.get(k) for k in ("running","category","quality","current","queue_len") if k in d})
    except Exception as e: print(f,"ERR",e)
PY
tail -20 streamer.log | grep -oiE "error[^ ]*|sign in|format|queue[^ ]*|download[^ ]*" | sort | uniq -c | head
exit 0
