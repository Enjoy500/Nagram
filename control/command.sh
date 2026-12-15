cd ~/gimajiw
bash watchdog.sh >/dev/null 2>&1 || true
pgrep -f runner.js >/dev/null || exit 61
pgrep -f streamer.py >/dev/null || exit 62
exit 0
