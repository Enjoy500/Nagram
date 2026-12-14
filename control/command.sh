cd ~/gimajiw
export PYTHONPATH=$PWD/telegram-live-streamer/pylibs
python3 -m yt_dlp --js-runtimes node --cookies cookies.txt -v -s "https://www.youtube.com/watch?v=TeHbyirsIRc" > /tmp/t.txt 2>&1 && exit 0
grep -qi "Sign in to confirm" /tmp/t.txt && exit 31
grep -qi "cookies are no longer valid\|cookies have expired\|invalid.*cookie" /tmp/t.txt && exit 32
grep -qi "HTTP Error 403" /tmp/t.txt && exit 33
grep -qi "Requested format is not available" /tmp/t.txt && exit 34
grep -qi "Unable to extract\|nsig\|signature" /tmp/t.txt && exit 35
exit 36
