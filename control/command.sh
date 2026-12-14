cd ~/gimajiw
FF=$(ls telegram-live-streamer/bin/ffmpeg 2>/dev/null || which ffmpeg)
$FF -hide_banner -protocols 2>/dev/null | grep -qw rtmps || exit 81
$FF -hide_banner -buildconf 2>/dev/null | grep -qiE "gnutls|openssl|tls" || exit 82
exit 0
