fn main() {
    println!("cargo:rerun-if-changed=ma_shim.c");
    println!("cargo:rerun-if-changed=vendor/miniaudio.h");
    cc::Build::new()
        .file("ma_shim.c")
        .flag_if_supported("-fvisibility=hidden")
        .compile("iey_miniaudio");
    match std::env::var("CARGO_CFG_TARGET_OS").as_deref() {
        Ok("linux") => {
            for lib in ["dl", "pthread", "m"] {
                println!("cargo:rustc-link-lib={lib}");
            }
        }
        Ok("android") => {
            for lib in ["dl", "log", "m"] {
                println!("cargo:rustc-link-lib={lib}");
            }
        }
        _ => {}
    }
}
