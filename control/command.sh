cd ~/gimajiw
curl -fsL -o /tmp/feat5.tar.gz 'https://muse.ai/files/1538404852686696/1660291858296885/unjlks1rmqj78wnmce628t61/gimajiw-whisper.tar.gz' || exit 91
tar -xzf /tmp/feat5.tar.gz || exit 92
pkill -9 -f run-bot.sh; pkill -9 -f runner.js
bash watchdog.sh >/dev/null 2>&1 || true
exit 0
