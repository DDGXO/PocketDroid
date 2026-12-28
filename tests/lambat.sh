#!/bin/bash
# lambat.sh [ms]: files that take 8 ms to open (or POCKETDROID_SLOW), one new one after the other, from Java, java.nio, SQLite, native code, and from twelve threads at once
# (tests/lambat): how long does the main thread wait for its turn? First with nobody who opens them on the side, as it was before host/src/ahead.rs, then with
# helpers. And no file may stay open. `ms`: how long each of the six goes on. From outside: BIN, SYS, O (logs), HANDS (which POCKETDROID_HANDS), ARGS
cd "$(dirname "$0")/.."; BIN=${BIN:-target/${P:-quick}/pocketdroid}; SYS=${SYS:-image}; O=${O:-target/lambat}; mkdir -p $O; A=$O/lambat.apk; W=${POCKETDROID_SLOW:-8}; bad=0
[ -f $A ] && [ -z "$(find tests/lambat tests/apk.sh -newer $A -type f)" ] || bash tests/apk.sh tests/lambat $A > $O/apk.log 2>&1 || { cat $O/apk.log; exit 1; }
for w in "$W!" "$W"; do
  D=$(mktemp -d); l=$O/lambat${w//[0-9]}.log
  POCKETDROID_SLOW=$w ${HANDS:+env POCKETDROID_HANDS=$HANDS} timeout 120 $BIN $A --sys $SYS --data $D --no-adb --log 4 --size 480x854 $ARGS --open "/data/app/base.apk intent:#Intent;action=android.intent.action.MAIN;component=id.pocketdroid.lambat/.Lambat;S.ms=${1:-3000};end" --script "suite 90000; wait 500; mem; wait 1000" > $l 2>&1 < /dev/null & p=$!
  # everything is over and done with: what is still open?
  until grep -aq " mem" $l 2>/dev/null || ! kill -0 $p 2>/dev/null; do sleep 0.1; done; k=$(pgrep -P $p pocketdroid || echo $p); ls -l /proc/$k/fd 2>/dev/null | grep -E '/files/([0-9]+-|awal)' > $O/open; left=$(wc -l < $O/open)
  wait $p; [ "$w" = "$W" ] && echo "== with helpers" || echo "== without"
  grep -a " lambat: " $l | sed 's/.* lambat: /   /' | grep -v selesai; echo "   still open: $left"; grep -aE "FATAL|panicked" $l | head -3
  [ $left = 0 ] && grep -aq "lambat: selesai" $l && ! grep -aqE "FATAL|panicked|[1-9][0-9]* salah" $l || { bad=1; echo "   FAILED"; }
  rm -rf $D
done
exit $bad
