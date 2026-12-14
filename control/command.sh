cd ~/gimajiw
pkill -f streamer.py; pkill -f ffmpeg
bash watchdog.sh >/dev/null 2>&1 || true
for i in $(seq 1 18); do
  if pgrep -f ffmpeg >/dev/null && [ "$(ls telegram-live-streamer/cache/ 2>/dev/null | wc -l)" -gt 0 ]; then exit 0; fi
  sleep 5
done
pgrep -f streamer.py >/dev/null || exit 61
pgrep -f ffmpeg >/dev/null || exit 62
exit 63
