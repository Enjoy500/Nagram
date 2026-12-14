cd ~/gimajiw
mv telegram-group-bot/local-bot/data/bot-state__stream-destinations.json /tmp/dest.json 2>/dev/null || true
pkill -9 -f run-streamer.sh; pkill -9 -f streamer.py; pkill -9 -f ffmpeg
bash watchdog.sh >/dev/null 2>&1 || true
exit 0
