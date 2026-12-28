//! Who takes addresses with a name of their own, for Windows: keys of this user in the registry, there as long as an answer may come.
//! What is ours has a mark, and nothing without it is ever changed.
use super::api::*;

/// The mark
const MARK: &str = "PocketDroid";
const USER: isize = 0x8000_0001u32 as i32 as isize;
const ALL: isize = 0x8000_0000u32 as i32 as isize;
struct Reg { create: unsafe extern "system" fn(isize, *const u16, u32, usize, u32, u32, usize, *mut isize, *mut u32) -> i32, open: unsafe extern "system" fn(isize, *const u16, u32, u32, *mut isize) -> i32, set: unsafe extern "system" fn(isize, *const u16, u32, u32, *const u8, u32) -> i32, get: unsafe extern "system" fn(isize, *const u16, usize, *mut u32, *mut u8, *mut u32) -> i32, close: unsafe extern "system" fn(isize) -> i32, cut: unsafe extern "system" fn(isize, *const u16) -> i32 }
fn reg() -> Option<Reg> {
    let f = |n: &std::ffi::CStr| Some(far("advapi32.dll", n)).filter(|x| *x != 0);
    unsafe { Some(Reg { create: std::mem::transmute(f(c"RegCreateKeyExW")?), open: std::mem::transmute(f(c"RegOpenKeyExW")?), set: std::mem::transmute(f(c"RegSetValueExW")?), get: std::mem::transmute(f(c"RegQueryValueExW")?), close: std::mem::transmute(f(c"RegCloseKey")?), cut: std::mem::transmute(f(c"RegDeleteTreeW")?) }) }
}
impl Reg {
    /// Is there such a key, and does it have our mark?
    fn look(&self, root: isize, p: &str) -> Option<bool> {
        let mut k = 0;
        unsafe {
            if (self.open)(root, wide(p).as_ptr(), 0, 0x2_0019, &mut k) != 0 { return None; }
            let r = (self.get)(k, wide(MARK).as_ptr(), 0, std::ptr::null_mut(), std::ptr::null_mut(), std::ptr::null_mut()) == 0;
            (self.close)(k);
            Some(r)
        }
    }
    fn put(&self, p: &str, v: &[(&str, &str)]) -> bool {
        let mut k = 0;
        unsafe {
            if (self.create)(USER, wide(p).as_ptr(), 0, 0, 0, 0x2_0006, 0, &mut k, std::ptr::null_mut()) != 0 { return false; }
            let ok = v.iter().all(|(n, s)| { let s = wide(s); (self.set)(k, wide(n).as_ptr(), 0, 1, s.as_ptr() as *const u8, s.len() as u32 * 2) == 0 });
            (self.close)(k);
            ok
        }
    }
}
/// Be the one for these names, all but those that somebody has already. Returns which.
pub fn claim(names: &[String], start: &[String]) -> Vec<String> {
    let Some(r) = reg() else { return vec![] };
    let mut l = vec![];
    for x in start { super::window::quote(&mut l, x); }
    let cmd = format!("{} --link \"%1\"", String::from_utf16_lossy(&l).replace('%', "%%"));
    names.iter().filter(|n| r.look(ALL, n) != Some(false) && { let p = format!("Software\\Classes\\{n}"); r.put(&p, &[(MARK, "1"), ("", &format!("URL:{n}")), ("URL Protocol", "")]) && r.put(&format!("{p}\\shell\\open\\command"), &[("", &cmd)]) }).cloned().collect()
}
/// Is this name there, with our mark?
pub fn ours(n: &str) -> bool { reg().is_some_and(|r| r.look(USER, &format!("Software\\Classes\\{n}")) == Some(true)) }
pub fn release(names: &[String]) { if let Some(r) = reg() { for n in names { let p = format!("Software\\Classes\\{n}"); if r.look(USER, &p) == Some(true) { unsafe { (r.cut)(USER, wide(&p).as_ptr()); } } } } }
/// It comes as a message to the window.
pub fn listen(_data: &str) {}
pub fn come() -> Option<String> { None }
pub fn send(data: &str, u: &str) -> bool { tell(LINK, &format!("{data}\n{u}")) }

// ---- a message to a window that is there ----
/// Who is there? Answers with its version.
pub const WELL: u32 = 0x8002;
/// As a number: 1.2.3 is 1_001_002_003
pub fn version() -> usize { env!("CARGO_PKG_VERSION").split('.').fold(1, |a, x| a * 1000 + x.parse::<usize>().unwrap_or(0) % 1000) }
/// What WM_COPYDATA brings: the folder of the device and an address for one of its apps, or files to open, a line for each
#[repr(C)] pub struct Copied { pub kind: usize, pub n: u32, pub p: *const u8 }
pub const LINK: usize = 0x4d4c_4e4b;
pub const FILES: usize = 0x4d4c_4e4c;
unsafe fn front(w: H) { if IsIconic(w) != 0 { ShowWindow(w, 9); } SetForegroundWindow(w); }
/// Give one of these to a device that runs, and bring it to the front.
/// The window itself says whether it is for it (its data folder, for an
/// address). False: no window took it just now.
pub fn tell(kind: usize, s: &str) -> bool {
    let (c, mut w) = (Copied { kind, n: s.len() as u32, p: s.as_ptr() }, 0);
    loop {
        // (one that is about to go may stand beside the next one)
        w = unsafe { FindWindowExW(0, w, wide(super::window::CLASS).as_ptr(), std::ptr::null()) };
        if w == 0 { return false; }
        let mut r = 0;
        unsafe { if SendMessageTimeoutW(w, 0x4a, 0, &c as *const Copied as isize, 2, 3000, &mut r) != 0 && r == 1 { front(w); return true; } }
    }
}
