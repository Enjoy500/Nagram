cd ~/gimajiw
pkill -f streamer.py; pkill -f ffmpeg
bash watchdog.sh >/dev/null 2>&1 || true
for i in $(seq 1 18); do
  python3 -c "import json,sys; d=json.load(open('telegram-group-bot/local-bot/data/bot-state__stream-status.json')); sys.exit(0 if d.get('current') else 1)" && exit 0
  sleep 5
done
pgrep -f streamer.py >/dev/null || exit 61
exit 71
