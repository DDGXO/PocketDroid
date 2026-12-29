#!/bin/bash
# build.sh <out dir> [version]: the parts of an app: base, a feature with code, a pack of data that comes with it (as Play Asset Delivery makes
# them), and what depends on the screen, the language and the processor. Signed, named as bundletool names them.
set -e
O=$(realpath -m "$1"); V=${2:-1}; cd "$(dirname "$0")/../.."; X=tests/bagian
B=${BT:-${ALAT:-$HOME/pocketdroid-alat}/android-15}; F=${PF:-${ALAT:-$HOME/pocketdroid-alat}/android-11/android.jar}; K=${KEY:-${ALAT:-$HOME/pocketdroid-alat}/debug.keystore}; T=$(mktemp -d); trap 'rm -rf $T' EXIT
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
ZIGPY=; for q in python3 $HOME/zig/bin/python ${ALAT:-$HOME/pocketdroid-alat}/../zig/bin/python; do $q -m ziglang version > /dev/null 2>&1 && ZIGPY=$q && break; done
if ! command -v clang > /dev/null 2>&1 && [ -n "$ZIGPY" ]; then
    clang() { za=(); for zx in "$@"; do case "$zx" in -fuse-ld=lld|-Wl,--unresolved-symbols=*) ;; --target=aarch64-linux-android*) za+=(--target=aarch64-linux-android) ;; *) za+=("$zx") ;; esac; done; $ZIGPY -m ziglang cc -mno-outline-atomics tests/outline-atomics.c "${za[@]}"; }
fi
sign() { $B/zipalign -f -p 4 $1 $T/al.apk && java -jar $B/lib/apksigner.jar sign --ks $K --ks-pass pass:android --out $2 $T/al.apk && rm -f $2.idsig; }
dex() { mkdir -p $T/c$1 $T/d$1; javac -nowarn --release 8 -cp $F:$T/cbase -d $T/c$1 "${@:3}" 2>&1 | grep -A3 error: || true; java -cp $B/lib/d8.jar com.android.tools.r8.D8 --release --min-api 26 --lib $F --classpath $T/cbase --output $T/d$1 $(find $T/c$1 -name "*.class"); (cd $T/d$1 && zip -q $2 classes.dex); }
man() { sed "s/android:versionCode=\"1\"/android:versionCode=\"$V\"/; s/android:versionName=\"1.0\"/android:versionName=\"$V.0\"/; s/SPLIT/$2/" $1 > $T/m.xml; echo $T/m.xml; }
mkdir -p $O $T/a $T/n $T/p/bin/Data $T/q
$B/aapt2 compile --dir $X/res -o $T/res.zip
$B/aapt2 link -o $T/base.apk -I $F --manifest $(man $X/AndroidManifest.xml) --java $T/gen --split $T/config.xhdpi.apk:xhdpi --split $T/config.ldpi.apk:ldpi --split $T/config.in.apk:in --split $T/config.fr.apk:fr $T/res.zip
dex base $T/base.apk $X/src/id/pocketdroid/bagian/Bagian.java $(find $T/gen -name "*.java")
echo aset > $T/a/fitur.txt
$B/aapt2 link -o $T/fitur.apk -I $F -I $T/base.apk --package-id 0x80 --allow-reserved-package-id --manifest $(man $X/fitur/AndroidManifest.xml) -A $T/a; dex fitur $T/fitur.apk $X/fitur/Fitur.java
# the data of a game: something big that lies in the APK as it is, something packed, and one in the main part as well
seq 1 10000 > $T/p/bin/Data/data.unity3d; seq 1 3000 > $T/p/bin/Data/level0.txt; echo pak > $T/p/aset.txt
$B/aapt2 link -o $T/aset.apk -I $F --manifest $(man $X/aset/AndroidManifest.xml) -A $T/p -0 unity3d
mkdir -p $T/q/assets/bin/Data; echo dasar > $T/q/assets/bin/Data/dasar.txt; (cd $T/q && zip -q $T/base.apk assets/bin/Data/dasar.txt)
for a in arm64_v8a:arm64-v8a armeabi_v7a:armeabi-v7a; do
    $B/aapt2 link -o $T/config.${a%:*}.apk -I $F --manifest $(man $X/fitur/config.xml ${a%:*}); mkdir -p $T/n/lib/${a#*:}
    clang --target=aarch64-linux-android30 -O2 -w -fPIC -shared -nostdlib -fuse-ld=lld -Wl,-soname,libbagian.so -o $T/n/lib/${a#*:}/libbagian.so $X/fitur/bagian.c ${LIBS:-${SYS:-image}/system/lib64}/{libandroid,libc}.so; (cd $T/n && zip -q0 $T/config.${a%:*}.apk lib/${a#*:}/*.so)
done
for a in base fitur aset config.xhdpi config.ldpi config.in config.fr config.arm64_v8a config.armeabi_v7a; do sign $T/$a.apk $O/$a.apk; done
