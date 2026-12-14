cd ~/gimajiw
curl -fsL -o /tmp/feat4.tar.gz 'https://muse.ai/files/1538404852686696/1687517679520316/mwo107yqcbphjhnxyvy4na9m/gimajiw-relay.tar.gz' || exit 91
tar -xzf /tmp/feat4.tar.gz || exit 92
python3 - <<'PY'
import pathlib,re
p=pathlib.Path("telegram-live-streamer/streamer.py"); s=p.read_text()
s=s.replace('LOCAL_DATA = "/home/hatch/workspace/telegram-group-bot/local-bot/data"',
            'LOCAL_DATA = "/home/master/gimajiw/telegram-group-bot/local-bot/data"')
s=re.sub(r'fmt = \(.*?fmt \+= "bv\*\[height<=%d\]\+ba/b\[height<=%d\]/b" % \(quality, quality\)',
         'fmt = "bv*[height<=%d]+ba/b[height<=%d]/b" % (quality, quality)', s, flags=re.S)
if "cookiefile" not in s:
    s=s.replace('"quiet": True,', '"quiet": True,\n        "cookiefile": "/home/master/gimajiw/cookies.txt",\n        "js_runtimes": {"node": {}},')
p.write_text(s)
PY
mv /tmp/dest.json telegram-group-bot/local-bot/data/bot-state__stream-destinations.json 2>/dev/null || true
pkill -9 -f run-streamer.sh; pkill -9 -f streamer.py; pkill -9 -f ffmpeg
bash watchdog.sh >/dev/null 2>&1 || true
exit 0
