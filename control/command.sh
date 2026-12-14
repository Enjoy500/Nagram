cd ~/gimajiw
echo "size=$(wc -c < cookies.txt) lines=$(wc -l < cookies.txt)"
grep -c "youtube" cookies.txt || true
grep -q "LOGIN_INFO" cookies.txt && echo HAS_LOGIN || echo NO_LOGIN
grep -q "__Secure-3PSID" cookies.txt && echo HAS_PSID || echo NO_PSID
head -2 cookies.txt | cut -c1-60
export PYTHONPATH=$PWD/telegram-live-streamer/pylibs
python3 -m yt_dlp --js-runtimes node --cookies cookies.txt --extractor-args "youtube:player_client=web" -s "https://www.youtube.com/watch?v=TeHbyirsIRc" >/tmp/t.txt 2>&1 && exit 0
grep -oE "Sign in to confirm|cookies.*expired|HTTP Error [0-9]+|ERROR: \[[a-z]+\] [^:]*" /tmp/t.txt | head -3
exit 7
