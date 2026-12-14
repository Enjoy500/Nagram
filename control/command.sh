cd ~/gimajiw
[ -f cookies.txt ] || exit 9
grep -q "LOGIN_INFO" cookies.txt || exit 22
grep -q "__Secure-3PSID" cookies.txt || exit 23
grep -q "youtube" cookies.txt || exit 24
exit 21
