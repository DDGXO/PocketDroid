//! The runtime's side of java/pocketdroid/Codec.java, and the way natives of the framework's
//! media classes get there.
use super::view::*;
use crate::class::*;
use crate::gfx::paint::Bmp;
use crate::video::*;
use crate::vm::*;
use std::rc::Rc;

/// Answer a native method with the static Java method of the same name in a class of ours.
fn java(vm: &mut Vm, a: A) -> NRes { ours(vm, a, "Lpocketdroid/Codec;") }
fn player(vm: &mut Vm, a: A) -> NRes { ours(vm, a, "Lpocketdroid/Player;") }
fn extract(vm: &mut Vm, a: A) -> NRes { ours(vm, a, "Lpocketdroid/Extract;") }
fn mux(vm: &mut Vm, a: A) -> NRes { ours(vm, a, "Lpocketdroid/Muxer;") }
fn meta(vm: &mut Vm, a: A) -> NRes { ours(vm, a, "Lpocketdroid/Meta;") }
pub fn ours(vm: &mut Vm, a: A, class: &str) -> NRes {
    let m = vm.cm;
    let to = match vm.ext.fw.java.get(&m) { Some(t) => *t, None => {
        let n = String::from_utf8_lossy(vm.mname(m)).into_owned();
        let d = String::from_utf8_lossy(&vm.mdesc(m)).into_owned();
        let d = if vm.mth(m).access() & ACC_STATIC != 0 { d } else { format!("({}{}", String::from_utf8_lossy(vm.cls(vm.mth(m).class).desc()), &d[1..]) };
        let c = vm.boot(class);
        let t = vm.method(c, &n, &d);
        vm.ext.fw.java.insert(m, t);
        t
    } };
    let c = vm.mth(to).class;
    let t = vm.t();
    vm.ensure_init(t, c)?;
    let n: usize = vm.mshorty(to)[1..].iter().map(|c| if matches!(c, b'J' | b'D') { 2 } else { 1 }).sum();
    let args: Vec<u32> = (0..n).map(|i| a.u(i)).collect();
    Err(Trap::call(to, &args))
}
fn dec(h: i64) -> &'static mut Decoder { unsafe { &mut *(h as usize as *mut Decoder) } }
fn pic(h: i64) -> &'static Rc<Shot> { unsafe { &*(h as usize as *const Rc<Shot>) } }

// ---- the Opus encoder of the computer ----
// PocketDroid has an Opus decoder of its own (sound/opus.rs) but no
// encoder; a screen server (scrcpy) asks MediaCodec for one by default
// and gives up on the whole session without it. The computer almost
// always has libopus (every browser and ffmpeg brings it), so it is
// loaded where it is, and where there is none the encoder says so
// instead of pretending. OPUS_APPLICATION_AUDIO = 2049.
#[cfg(unix)]
mod opus_sys {
    use std::ffi::{c_char, c_int, c_void};
    extern "C" { fn dlopen(name: *const c_char, flag: c_int) -> *mut c_void; fn dlsym(h: *mut c_void, name: *const c_char) -> *mut c_void; }
    pub fn load() -> Option<super::OpusLib> {
        let mut names: Vec<String> = vec![];
        if let Ok(v) = std::env::var("POCKETDROID_OPUS_LIB") { names.push(v); }
        if let Ok(exe) = std::env::current_exe() { if let Some(d) = exe.parent() { names.push(d.join("lib/libopus.so.0").to_string_lossy().into_owned()); names.push(d.join("libopus.so.0").to_string_lossy().into_owned()); } }
        names.extend(["libopus.so.0", "libopus.so"].iter().map(|s| s.to_string()));
        for n in names {
            let c = std::ffi::CString::new(n).ok()?;
            let h = unsafe { dlopen(c.as_ptr(), 2) }; // RTLD_NOW
            if h.is_null() { continue; }
            let sym = |s: &str| { let c = std::ffi::CString::new(s).unwrap(); unsafe { dlsym(h, c.as_ptr()) } };
            let (create, encode, destroy, ctl) = (sym("opus_encoder_create"), sym("opus_encode"), sym("opus_encoder_destroy"), sym("opus_encoder_ctl"));
            if [create, encode, destroy, ctl].iter().any(|f| f.is_null()) { continue; }
            return Some(super::OpusLib { create: unsafe { std::mem::transmute(create) }, encode: unsafe { std::mem::transmute(encode) }, destroy: unsafe { std::mem::transmute(destroy) }, ctl: unsafe { std::mem::transmute(ctl) } });
        }
        None
    }
}
#[cfg(windows)]
mod opus_sys {
    use std::ffi::{c_char, c_void};
    extern "system" { fn LoadLibraryA(name: *const c_char) -> *mut c_void; fn GetProcAddress(h: *mut c_void, name: *const c_char) -> *mut c_void; }
    pub fn load() -> Option<super::OpusLib> {
        let mut names: Vec<String> = vec![];
        if let Ok(v) = std::env::var("POCKETDROID_OPUS_LIB") { names.push(v); }
        if let Ok(exe) = std::env::current_exe() { if let Some(d) = exe.parent() { for f in ["libopus-0.dll", "opus.dll", "lib/libopus-0.dll"] { names.push(d.join(f).to_string_lossy().into_owned()); } } }
        names.extend(["libopus-0.dll", "opus.dll"].iter().map(|s| s.to_string()));
        for n in names {
            let c = std::ffi::CString::new(n).ok()?;
            let h = unsafe { LoadLibraryA(c.as_ptr()) };
            if h.is_null() { continue; }
            let sym = |s: &str| { let c = std::ffi::CString::new(s).unwrap(); unsafe { GetProcAddress(h, c.as_ptr()) } };
            let (create, encode, destroy, ctl) = (sym("opus_encoder_create"), sym("opus_encode"), sym("opus_encoder_destroy"), sym("opus_encoder_ctl"));
            if [create, encode, destroy, ctl].iter().any(|f| f.is_null()) { continue; }
            return Some(super::OpusLib { create: unsafe { std::mem::transmute(create) }, encode: unsafe { std::mem::transmute(encode) }, destroy: unsafe { std::mem::transmute(destroy) }, ctl: unsafe { std::mem::transmute(ctl) } });
        }
        None
    }
}
#[cfg(not(any(unix, windows)))]
mod opus_sys { pub fn load() -> Option<super::OpusLib> { None } }
pub struct OpusLib {
    create: unsafe extern "C" fn(i32, i32, i32, *mut i32) -> *mut std::ffi::c_void,
    encode: unsafe extern "C" fn(*mut std::ffi::c_void, *const i16, i32, *mut u8, i32) -> i32,
    destroy: unsafe extern "C" fn(*mut std::ffi::c_void),
    ctl: unsafe extern "C" fn(*mut std::ffi::c_void, i32, i32) -> i32,
}
fn opus_lib() -> Option<&'static OpusLib> {
    static LIB: std::sync::OnceLock<Option<OpusLib>> = std::sync::OnceLock::new();
    LIB.get_or_init(opus_sys::load).as_ref()
}
pub struct OpusEnc { enc: *mut std::ffi::c_void, ch: i32, frame: i32 }

pub fn register(n: &mut Nats) {
    n.class("Landroid/media/MediaCodecList;");
    for s in ["native_init", "native_getCodecCount", "getCodecName", "getCanonicalName", "getAttributes", "getSupportedTypes", "findCodecByName", "native_getGlobalSettings", "getCodecCapabilities"] { n.n(s, java); }
    n.class("Landroid/media/MediaCodec;");
    for s in ["native_init", "native_setup", "native_finalize", "native_release", "native_reset", "native_setCallback", "native_enableOnFrameRenderedListener", "native_configure", "native_setSurface", "native_setInputSurface", "native_start", "native_stop", "native_flush",
        "native_dequeueInputBuffer", "native_queueInputBuffer", "native_dequeueOutputBuffer", "releaseOutputBuffer(IZZJ)V", "getBuffer", "getBuffers", "getImage", "getFormatNative", "getOutputFormatNative", "native_getMetrics", "getOwnCodecInfo", "getCanonicalName", "createInputSurface", "createPersistentInputSurface", "native_createPersistentInputSurface", "native_releasePersistentInputSurface", "setInputSurface", "signalEndOfInputStream"] { n.n(s, java); }
    n.n("setParameters([Ljava/lang/String;[Ljava/lang/Object;)V", java);
    n.n("setVideoScalingMode", |_, _| Ok(0));

    n.class("Landroid/media/MediaPlayer;");
    n.n("native_init", |_, _| Ok(0));
    for s in ["_getAudioStreamType", "_notifyAt", "_pause", "_prepare", "_release", "_reset", "_seekTo", "_setAudioStreamType", "_setAuxEffectSendLevel", "_setDataSource(Landroid/media/MediaDataSource;)V", "_setDataSource(Ljava/io/FileDescriptor;JJ)V", "_setVideoSurface", "_setVolume", "_start", "_stop",
        "nativeSetDataSource", "native_applyVolumeShaper", "native_enableDeviceCallback", "native_finalize", "native_getMetadata", "native_getMetrics", "native_getRoutedDeviceId", "native_getVolumeShaperState", "native_invoke", "native_setMetadataFilter", "native_setOutputDevice", "native_setRetransmitEndpoint",
        "native_setup", "setParameter", "attachAuxEffect", "getAudioSessionId", "getCurrentPosition", "getDuration", "getPlaybackParams", "getSyncParams", "getVideoHeight", "getVideoWidth", "isLooping", "isPlaying", "prepareAsync", "setAudioSessionId", "setLooping(Z)V", "setNextMediaPlayer", "setPlaybackParams", "setSyncParams"] { n.n(s, player); }

    n.class("Landroid/media/MediaExtractor;");
    n.n("native_init", |_, _| Ok(0));
    for s in ["getFileFormatNative", "getTrackFormatNative", "nativeSetDataSource", "nativeSetMediaCas", "native_finalize", "native_getAudioPresentations", "native_getMetrics", "native_setup", "advance", "getCachedDuration", "getSampleCryptoInfo", "getSampleFlags", "getSampleSize", "getSampleTime",
        "getSampleTrackIndex", "getTrackCount", "hasCacheReachedEndOfStream", "readSampleData", "release", "seekTo", "selectTrack", "setDataSource(Landroid/media/MediaDataSource;)V", "setDataSource(Ljava/io/FileDescriptor;JJ)V", "unselectTrack"] { n.n(s, extract); }

    n.class("Landroid/media/MediaMuxer;");
    for s in ["nativeSetup", "nativeRelease", "nativeStart", "nativeStop", "nativeAddTrack", "nativeSetOrientationHint", "nativeSetLocation", "nativeWriteSampleData"] { n.n(s, mux); }

    n.class("Landroid/media/MediaMetadataRetriever;");
    n.n("native_init", |_, _| Ok(0));
    for s in ["_setDataSource", "setDataSource(Ljava/io/FileDescriptor;JJ)V", "nativeExtractMetadata", "getEmbeddedPicture(I)[B", "native_setup", "native_finalize", "release",
        "_getFrameAtTime", "_getFrameAtIndex", "_getImageAtIndex", "getThumbnailImageAtIndex"] { n.n(s, meta); }

    n.class("Lpocketdroid/Codec;");
    n.n("open", |_, a| Ok(crate::handle(if a.u(0) == 1 { Decoder::hevc() } else { Decoder::new() })));
    n.n("fits", |_, a| { let d = dec(a.j(0)); Ok(if d.size().is_some() { 1 } else if d.bad() > 0 { -1i64 as u64 } else { 0 }) });
    n.n("close", |_, a| { unsafe { drop(Box::from_raw(dec(a.j(0)))) } Ok(0) });
    n.n("push", |_, a| { dec(a.j(0)).push(unsafe { std::slice::from_raw_parts(a.j(2) as usize as *const u8, a.u(4) as usize) }, a.j(5)); Ok(0) });
    n.n("work", |_, a| Ok(dec(a.j(0)).work(a.u(2) as usize) as u64));
    n.n("due", |_, a| Ok(dec(a.j(0)).due() as u64));
    n.n("drain", |_, a| { dec(a.j(0)).drain(); Ok(0) });
    n.n("flush", |_, a| { dec(a.j(0)).flush(); Ok(0) });
    n.n("next", |_, a| Ok(dec(a.j(0)).frame().map_or(0, crate::handle)));
    n.n("time", |_, a| Ok(pic(a.j(0)).pts as u64));
    n.n("size", |vm, a| { let f = pic(a.j(0)); let c = f.crop; Ok(vm.arr_ints(&[f.w as i32, f.h as i32, c[0] as i32, c[1] as i32, c[2] as i32, c[3] as i32]) as u64) });
    n.n("want", |_, a| { pic(a.j(0)).want(); Ok(0) });
    // as a bitmap, which holds on to the picture
    n.n("picture", |vm, a| { let f = pic(a.j(0)).clone(); f.look(); super::graphics::new_bitmap(vm, Bmp::video(f), 160, None, false) });
    n.n("free(J)V", |_, a| { unsafe { drop(Box::from_raw(a.j(0) as usize as *mut Rc<Shot>)) } Ok(0) });
    n.n("show(JLandroid/view/Surface;JI)V", |vm, a| {
        let h = vm.get_field(a.r(2), "mNativeObject") as usize;
        if h == 0 { return Ok(0); }
        let s = unsafe { &*(h as *const SurfRc) }.clone();
        let now = vm.host.now();
        // an app that looks at every picture is given the time for it
        if s.borrow().line.as_ref().is_some_and(|l| l.full(now)) { vm.t().wake_at = now + 1_000_000; return Err(Trap::Block(Wait::Sleep)); }
        // an ImageReader gets it as it is
        let turn = if s.borrow().line.is_some() { 0 } else { (a.i(5) / 90) as u8 & 3 };
        let f = pic(a.j(0));
        queue_at(vm, &s, Rc::new(Bmp::video(if turn != 0 { f.turned(turn) } else { f.clone() })), a.j(3));
        Ok(0)
    });
    n.n("opusOpen", |vm, a| {
        let (rate, ch, bitrate) = (a.i(0), a.i(1).clamp(1, 2), a.i(2));
        let Some(lib) = opus_lib() else { vm.log(4, "Codec", "no Opus encoder: libopus was not found on this computer"); return Ok(0) };
        let mut err = 0;
        let enc = unsafe { (lib.create)(rate, ch, 2049, &mut err) };
        if enc.is_null() || err != 0 { vm.log(4, "Codec", &format!("opus_encoder_create({rate}, {ch}) failed: {err}")); return Ok(0); }
        if bitrate > 0 { unsafe { (lib.ctl)(enc, 4002, bitrate); } } // OPUS_SET_BITRATE
        vm.log(4, "Codec", &format!("Opus encoder: {rate} Hz, {ch} channel(s), {bitrate} bit/s"));
        Ok(crate::handle(Box::new(OpusEnc { enc, ch, frame: rate / 50 })) as u64)
    });
    n.n("opusEncode", |_, a| {
        let e = unsafe { &mut *(a.j(0) as usize as *mut Box<OpusEnc>) };
        let Some(lib) = opus_lib() else { return Ok(-1i64 as u64) };
        let n = unsafe { (lib.encode)(e.enc, a.j(2) as usize as *const i16, e.frame, a.j(5) as usize as *mut u8, a.i(7)) };
        let _ = e.ch;
        Ok(n as i64 as u64)
    });
    n.n("opusClose", |_, a| {
        let e = unsafe { Box::from_raw(a.j(0) as usize as *mut Box<OpusEnc>) };
        if let Some(lib) = opus_lib() { unsafe { (lib.destroy)(e.enc) }; }
        Ok(0)
    });
    n.n("beat", |vm, a| Ok(super::pulse::near(vm, a.j(0).max(0) as u64)));
    n.n("every", |vm, _| { super::pulse::next(vm); Ok(vm.ext.fw.pulse.every()) });
    n.n("rest(Landroid/view/Surface;)V", |vm, a| { let h = if a.r(0) == 0 { 0 } else { vm.get_field(a.r(0), "mNativeObject") as usize }; if h != 0 { super::view::rest(unsafe { &*(h as *const SurfRc) }); } Ok(0) });
    n.n("copy", |vm, a| {
        let f = pic(a.j(0));
        f.look();
        let p = vm.get_field(a.r(2), "address") as usize;
        let [l, t, w, h] = f.crop;
        if (vm.get_field(a.r(2), "capacity") as usize) < w * h * 3 / 2 { return Ok(0); }
        let o = unsafe { std::slice::from_raw_parts_mut(p as *mut u8, w * h * 3 / 2) };
        let mut at = 0;
        for k in 0..3 { let s = (k > 0) as usize; let (b, st) = f.plane(k); for y in 0..h >> s { let n = w >> s; o[at..at + n].copy_from_slice(&f.px[b + ((t >> s) + y) * st + (l >> s)..][..n]); at += n; } }
        Ok(at as u64)
    });
}
