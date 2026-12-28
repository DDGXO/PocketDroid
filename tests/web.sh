#!/bin/bash
# web.sh [more arguments for pocketdroid]: what apps expect from a WebView, with the browser that is on this computer (or POCKETDROID_BROWSER). Without
# one there is nothing to test. The browser does not run as root with its protection on, so root lends this to the user nobody.
cd "$(dirname "$0")/.."
B=${POCKETDROID_BROWSER:-$(command -v chromium chromium-browser google-chrome-stable google-chrome microsoft-edge brave-browser; ls -d /opt/google/chrome/chrome 2>/dev/null)}; B=$(echo "$B" | head -1)
[ -n "$B" ] || { echo "no browser here, so no web pages"; echo "0 ok, 0 failed"; exit 0; }
[ -f target/web.apk ] && [ -z "$(find tests/web tests/apk.sh -newer target/web.apk -type f)" ] || bash tests/apk.sh tests/web target/web.apk > /dev/null || exit 1
D=$(mktemp -d); mkdir $D/home; R=; [ "$(id -u)" = 0 ] && { chmod 755 $D; chown nobody $D/home; R="runuser -u nobody --"; }
python3 tests/web.py > $D/port & S=$!
while [ ! -s $D/port ]; do sleep 0.05; done
$R env HOME=$D/home POCKETDROID_BROWSER="$B" timeout ${T:-100} "$PWD/target/${P:-debug}/pocketdroid" "$PWD/target/web.apk" --sys ${SYS:-image} --data $D/home/root --net --prop debug.port=$(cat $D/port) --log 4 "$@" --script "${SCRIPT:-suite 90000; mem}" > $D/log 2>&1
kill $S
awk '/Uji: .*FAILED|panick|Crash/ { n = 5; print substr($0, 1, 240); next } n > 0 { n--; print substr($0, 1, 160) }' $D/log
F=$(grep -c 'Uji: .*: FAILED' $D/log); N=$(grep -c 'Uji: .*: ok' $D/log)
# a browser was there but no test ran at all (the program could not even start,
# say): that is a failure, not a quiet pass
[ $((N + F)) -gt 0 ] || { echo "web: no test ran: $(head -1 $D/log)"; F=1; }
echo "$N ok, $F failed"; cp $D/log /tmp/web.log; rm -rf $D; [ $F = 0 ]
