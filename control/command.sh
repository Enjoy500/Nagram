cd ~/gimajiw
ls telegram-live-streamer/cache/ 2>/dev/null | wc -l
grep -qiE "error|sign in" streamer.log && echo HAS_ERRORS
tail -3 streamer.log
cat telegram-group-bot/local-bot/data/bot-state__stream-status.json 2>/dev/null | head -c 300; echo
exit 0
