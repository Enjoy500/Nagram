cd ~/gimajiw
python3 - <<'PY'
import json,sys
try:
    d=json.load(open("telegram-group-bot/local-bot/data/bot-state__stream-status.json"))
    print({k:d.get(k) for k in d if k not in ("key","url")})
    sys.exit(0 if d.get("current") else 71)
except Exception as e:
    print(e); sys.exit(72)
PY
