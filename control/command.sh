cd ~/gimajiw
pkill -9 -f run-streamer.sh; pkill -9 -f streamer.py; pkill -9 -f ffmpeg
rm -rf telegram-live-streamer/cache/*
bash watchdog.sh >/dev/null 2>&1 || true
for i in $(seq 1 24); do
  python3 -c "import json,sys; d=json.load(open('telegram-group-bot/local-bot/data/bot-state__stream-status.json')); sys.exit(0 if d.get('current') else 1)" && exit 0
  sleep 5
done
exit 71
