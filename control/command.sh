cd ~/gimajiw
pgrep -f wireproxy || (nohup ./wireproxy -c wgcf-profile.conf > wireproxy.log 2>&1 &)
sleep 5
IP=$(curl -s --max-time 15 --socks5-hostname 127.0.0.1:1080 https://ipinfo.io/ip)
[ -z "$IP" ] && exit 8
PYTHONPATH=$PWD/telegram-live-streamer/pylibs python3 -m yt_dlp --js-runtimes node --proxy socks5://127.0.0.1:1080 -s "https://www.youtube.com/watch?v=TeHbyirsIRc" > /tmp/yt-test.txt 2>&1 && exit 0 || exit 7
