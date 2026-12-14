set -x
cd ~/gimajiw
if [ ! -x wireproxy ]; then
  curl -fL -o wireproxy.tar.gz https://github.com/pufferffish/wireproxy/releases/download/v1.0.9/wireproxy_linux_amd64.tar.gz
  tar -xzf wireproxy.tar.gz
  curl -fL -o wgcf https://github.com/ViRb3/wgcf/releases/download/v2.2.22/wgcf_2.2.22_linux_amd64
  chmod +x wgcf wireproxy
  ./wgcf register --accept-tos
  ./wgcf generate
  printf '\n[Socks5]\nBindAddress = 127.0.0.1:1080\n' >> wgcf-profile.conf
fi
pgrep -f wireproxy || (nohup ./wireproxy -c wgcf-profile.conf > wireproxy.log 2>&1 &)
sleep 5
curl -s --max-time 15 --socks5-hostname 127.0.0.1:1080 https://ipinfo.io/ip; echo
PYTHONPATH=$PWD/telegram-live-streamer/pylibs python3 -m yt_dlp --js-runtimes node --proxy socks5://127.0.0.1:1080 -s "https://www.youtube.com/watch?v=TeHbyirsIRc" && echo TEST_OK
# retry2
