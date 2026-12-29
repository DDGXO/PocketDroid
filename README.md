<p align="center">
  <img src="assets/banner.svg" alt="PocketDroid: an entire Android emulator in 50 MB of RAM" width="100%">
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache%202.0-2747FF" alt="License: Apache 2.0"></a>
  <img src="https://img.shields.io/badge/runs%20on-Windows%20%C2%B7%20Linux%20%C2%B7%20browser-2747FF" alt="Runs on Windows, Linux and in the browser">
  <img src="https://img.shields.io/badge/Android-11%20(API%2030)-2747FF" alt="Android 11, API 30">
</p>

PocketDroid is the DGXO fork of [Tinydroid](https://github.com/zhinea/tinydroid) (Apache-2.0, see [NOTICE](NOTICE)), based on commit `03dd035`. This branch adds a root filesystem, `adb root`, and a local image with Google Play, Google Play services and Google Services Framework; that image contains Google APKs and is not published.

**The same app on the same Android™ 11: 2,962 MB of RAM in Android Studio's emulator, 6 MB in PocketDroid.**

PocketDroid runs Android apps without running a phone. There is no emulated computer, no kernel to boot and nothing to switch on in the BIOS. Start it, drag an APK into the window, and use the app.

So it is not an emulator. It is a compatibility layer, like [Wine](https://www.winehq.org), but for Android apps.

| [Markor](https://f-droid.org/packages/net.gsantner.markor/) open on Android 11 | Android Studio's emulator | PocketDroid |
|---|---|---|
| Memory | 2,962 MB | 6 MB |
| On the disk | 3.2 GB | 120 MB |
| Virtualization | needed to be fast | not needed |

An app that somebody is using takes more than one that waits: 25 MB on average over 84 open-source apps, Android included. [How this was measured](docs/usage.md#measurements)

It is experimental. Most of the open-source apps we tried work, some do not: see [what works](#what-works).

## Get it

**Windows** (64-bit, Windows 10 1803 or newer): unpack the PocketDroid ZIP you were given, run `pocketdroid.exe` and drag an APK into the window. The program is not signed, so Windows may ask once whether you trust it. There is no public download of this branch: its local image contains Google APKs and is not published, and the upstream Tinydroid releases are a different program (no root, no Google services).

**Linux** (x86-64): unpack the PocketDroid `.tar.xz` you were given or [build it](docs/building.md), then

    ./pocketdroid --serve 8080 --net

and open http://localhost:8080.

**Browser**: the same runtime as WebAssembly, slower, without a JIT. See [building.md](docs/building.md).

## For app developers

    adb connect localhost:5555
    adb install app-debug.apk
    adb logcat

Android Studio, Gradle, Flutter and React Native find the device like any other. On Linux, start it with `--adb` for that. `logcat`, `am instrument`, `run-as`, `forward` and `reverse` work, and your app reaches the computer as `10.0.2.2`, as in the official emulator. Only a debugger (JDWP) is missing so far. [More about adb](docs/usage.md#developing-with-adb)

## How it fits into 50 MB

Emulators run a whole phone: a kernel, its drivers, some hundred processes. PocketDroid leaves the phone away and keeps what apps see of it.

- **One process.** The framework of AOSP 11 runs on an own virtual machine for DEX code with a JIT, next to the app.
- **ARM64 libraries** are translated to x86-64 while they run. There is no guest kernel: their system calls are answered by PocketDroid.
- **System services**, windows, text, OpenGL ES and video decoders are written anew in Rust and Java, and take memory only when an app uses them.
- **Memory that nobody touches** is packed after a moment and unpacked when it is needed again.

The details are in [an architecture document](docs/architecture.md).

## Root, Google services, several devices

This branch is a rooted device with Google services, for its owner's own use:

- The filesystem is rooted: `su` gives uid 0, and `adb root` / `adb unroot` work.
- The local image carries Google Play, Google Play services and Google Services Framework. That image contains Google APKs and is not published; do not redistribute it.
- Several devices can run on one computer at once, each with its own data folder and its own ports (`--data`, `--serve`, `--adb`). One data folder is one device: starting a second process on the same folder is refused, because two writers would tear it.

  Two devices, side by side:

      ./pocketdroid --serve 8080 --adb 5555 --net --data storage-a
      ./pocketdroid --serve 8081 --adb 5556 --net --data storage-b

  The first is at http://localhost:8080 (`adb connect localhost:5555`), the second at http://localhost:8081 (`adb connect localhost:5556`). A third process on `storage-a` again, whatever ports it asks for, is refused at once: "PocketDroid is already running with the data folder storage-a. Give this one another folder (--data) and other ports (--serve, --adb), or close that one first."
- It still says honestly that it is PocketDroid. Apps that insist on a certified phone may not run, and signing in to Google is not guaranteed.

## What works

Apps made with Android's own views, Jetpack Compose, Flutter, React Native, web pages inside, or C and C++. OpenGL ES 3, video in H.264 and H.265, sound, files, the clipboard, split APKs, and the network.

Not there: camera, Bluetooth, 32-bit libraries. Google Play is in the local image, but a Google sign-in, push messages and downloads are not guaranteed to work end to end. Heavy 3D games stutter without a graphics card. Web pages inside apps need Chrome or Chromium on the computer. [All limitations](docs/usage.md#limitations)

## Contributing

An app that does not work is the most useful report there is: its name, where to get it, and the log. [CONTRIBUTING.md](CONTRIBUTING.md) says how to build, test and send a change. PocketDroid speaks English and Indonesian so far, and [another language is one text file](CONTRIBUTING.md#translating). [Documentation](docs/)

## Support

PocketDroid is free. A report about an app that fails, or a repair, helps most. (Upstream Tinydroid is a separate project; its sponsor page is not this fork's.)

## License

[Apache License 2.0](LICENSE). Android's system files and some libraries belong to others and have their own licenses, listed in [NOTICE](NOTICE).

Android is a trademark of Google LLC. PocketDroid is an independent project and has no connection with Google.
