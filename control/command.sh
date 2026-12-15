cd ~/gimajiw
curl -fsL -o /tmp/feat6.tar.gz 'https://muse.ai/files/1538404852686696/2257298848553637/7k8zraga6l2qq83itm6bit40/gimajiw-whisper2.tar.gz' || exit 91
tar -xzf /tmp/feat6.tar.gz || exit 92
pkill -9 -f run-bot.sh; pkill -9 -f runner.js
bash watchdog.sh >/dev/null 2>&1 || true
exit 0
