cd ~/gimajiw
pgrep -f runner.js >/dev/null || exit 61
pgrep -f streamer.py >/dev/null || exit 62
pgrep -f ffmpeg >/dev/null || exit 63
tail -3 telegram-live-streamer/encoder.log | grep -q "Input/output error" && exit 83
python3 -c "import json,sys; d=json.load(open('telegram-group-bot/local-bot/data/bot-state__stream-status.json')); sys.exit(0 if d.get('current') else 71)"
