cd ~/gimajiw
grep -c cookiefile telegram-live-streamer/streamer.py telegram-live-streamer/queue_builder.py
pgrep -af streamer.py || exit 12
pgrep -af runner.js || exit 13
ls -la telegram-live-streamer/cache 2>/dev/null | head -5
tail -3 streamer.log
exit 0
