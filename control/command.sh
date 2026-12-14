cd ~/gimajiw
chmod 600 cookies.txt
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
grep -c cookiefile telegram-live-streamer/streamer.py telegram-live-streamer/queue_builder.py
pkill -f streamer.py
bash watchdog.sh || true
for i in $(seq 1 12); do pgrep -f streamer.py >/dev/null && break; sleep 5; done
pgrep -af streamer.py || exit 12
ls telegram-live-streamer/cache 2>/dev/null | head
exit 0
