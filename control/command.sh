cd ~/gimajiw
python3 - <<'PY'
import json
p="telegram-live-streamer/streamer-state.json"
d=json.load(open(p)); d["category"]="وثائقيات قصيرة"; d["running"]=True
json.dump(d,open(p,"w"),ensure_ascii=False)
print(d)
PY
pkill -f streamer.py; pkill -f ffmpeg
bash watchdog.sh >/dev/null 2>&1 || true
for i in $(seq 1 24); do
  python3 -c "import json,sys; d=json.load(open('telegram-group-bot/local-bot/data/bot-state__stream-status.json')); sys.exit(0 if d.get('current') else 1)" && exit 0
  sleep 5
done
exit 71
