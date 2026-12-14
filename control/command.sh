cd ~/gimajiw
python3 -m pip install -q --target telegram-live-streamer/pylibs yt-dlp-ejs
export PYTHONPATH=$PWD/telegram-live-streamer/pylibs
python3 -m yt_dlp --js-runtimes node --cookies cookies.txt -s -f "bv*[height<=720]+ba/b[height<=720]" "https://www.youtube.com/watch?v=TeHbyirsIRc" > /tmp/t.txt 2>&1 && exit 0
grep -qi "Sign in to confirm" /tmp/t.txt && exit 31
grep -qi "Requested format" /tmp/t.txt && exit 34
exit 36
