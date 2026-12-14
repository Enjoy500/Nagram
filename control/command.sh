cd ~/gimajiw
ls telegram-group-bot/local-bot/data/ | grep -i rtmp || exit 41
pgrep -af ffmpeg || exit 42
tail -5 streamer.log
exit 0
