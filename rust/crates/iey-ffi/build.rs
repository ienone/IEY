fn main() {
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("macos") {
        println!("cargo:rerun-if-changed=now_playing.m");
        cc::Build::new()
            .file("now_playing.m")
            .flag("-fobjc-arc")
            .flag("-fblocks")
            .compile("iey_now_playing");
        for framework in [
            "Foundation",
            "AppKit",
            "MediaPlayer",
            "QuartzCore",
            "ImageIO",
        ] {
            println!("cargo:rustc-link-lib=framework={framework}");
        }
    }
}
