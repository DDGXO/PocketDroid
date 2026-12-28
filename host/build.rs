//! Icon, version and manifest of the Windows program. host/win/pocketdroid.o is made from pocketdroid.rc by
//! `zig rc /:auto-includes none /:output-format coff /:target x64 pocketdroid.rc pocketdroid.o`.
//! And with POCKETDROID_OWN=<file.zip> those parts of the image that belong to this very version: see `own.rs`.
fn main() {
    println!("cargo:rerun-if-changed=win/pocketdroid.o");
    if std::env::var("CARGO_CFG_WINDOWS").is_ok() { println!("cargo:rustc-link-arg-bins={}/win/pocketdroid.o", std::env::var("CARGO_MANIFEST_DIR").unwrap()); }
    println!("cargo:rerun-if-env-changed=POCKETDROID_OWN");
    let own = std::env::var("POCKETDROID_OWN").unwrap_or_default();
    if !own.is_empty() { println!("cargo:rerun-if-changed={own}"); }
    let b = if own.is_empty() { vec![] } else { std::fs::read(&own).expect("POCKETDROID_OWN") };
    std::fs::write(format!("{}/own.zip", std::env::var("OUT_DIR").unwrap()), b).unwrap();
}
