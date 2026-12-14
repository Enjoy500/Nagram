cd ~/gimajiw
pgrep -f wireproxy || (nohup ./wireproxy -c wgcf-profile.conf > wireproxy.log 2>&1 &)
pgrep -f "pot-provider/server" || (cd pot-provider/server && nohup node build/main.js > ~/gimajiw/pot.log 2>&1 &)
sleep 5
export PYTHONPATH=$PWD/telegram-live-streamer/pylibs
python3 -m yt_dlp --js-runtimes node --proxy socks5://127.0.0.1:1080 --extractor-args "youtube:player_client=web" -s "https://www.youtube.com/watch?v=TeHbyirsIRc" >/tmp/t1.txt 2>&1 && exit 0
python3 -m yt_dlp --js-runtimes node --extractor-args "youtube:player_client=web" -s "https://www.youtube.com/watch?v=TeHbyirsIRc" >/tmp/t2.txt 2>&1 && exit 11
exit 7
