cd ~/gimajiw
[ -f cookies.txt ] || exit 9
chmod 600 cookies.txt
export PYTHONPATH=$PWD/telegram-live-streamer/pylibs
python3 -m yt_dlp --js-runtimes node --cookies cookies.txt -s "https://www.youtube.com/watch?v=TeHbyirsIRc" > /tmp/yt-cookies.txt 2>&1 || exit 7
python3 - <<'PY'
import pathlib
ck = '"/home/master/gimajiw/cookies.txt"'
p = pathlib.Path("telegram-live-streamer/streamer.py"); s = p.read_text()
if "cookiefile" not in s:
    s = s.replace('opts = {"quiet": True, "no_warnings": True, "skip_download": True}',
                  'opts = {"quiet": True, "no_warnings": True, "skip_download": True, "cookiefile": ' + ck + ', "js_runtimes": {"node": {}}}')
    s = s.replace('"fragment_retries": 3,\n    }',
                  '"fragment_retries": 3,\n        "cookiefile": ' + ck + ',\n        "js_runtimes": {"node": {}},\n    }')
    p.write_text(s)
p = pathlib.Path("telegram-live-streamer/queue_builder.py"); s = p.read_text()
if "cookiefile" not in s:
    s = s.replace('"playlistend": per_query,\n    }',
                  '"playlistend": per_query,\n        "cookiefile": ' + ck + ',\n        "js_runtimes": {"node": {}},\n    }')
    p.write_text(s)
print("patched")
PY
pkill -f streamer.py
bash watchdog.sh || true
pgrep -af streamer.py || exit 12
exit 0
