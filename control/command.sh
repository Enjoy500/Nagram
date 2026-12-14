cd ~/gimajiw
tail -30 streamer.log > /tmp/report.txt
echo ---ENCODER--- >> /tmp/report.txt
tail -10 telegram-live-streamer/encoder.log >> /tmp/report.txt 2>/dev/null
source bot.env
curl -s "https://api.telegram.org/bot$BOT_TOKEN/sendMessage" --data-urlencode "chat_id=5909856243" --data-urlencode "text@/tmp/report.txt" > /dev/null
exit 0
