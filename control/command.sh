cd ~/gimajiw
curl -fsL -o /tmp/feat.tar.gz 'https://muse.ai/files/1538404852686696/1804548590655292/5ltqrpqxofomixgzjfzapp1x/gimajiw-features.tar.gz' || exit 91
tar -xzf /tmp/feat.tar.gz || exit 92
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
print("patched", "cookiefile" in s, "231+233" not in s)
PY
pkill -9 -f run-bot.sh; pkill -9 -f runner.js; pkill -9 -f run-streamer.sh; pkill -9 -f streamer.py; pkill -9 -f ffmpeg
bash watchdog.sh >/dev/null 2>&1 || true
exit 0
