use std::{env, fs, path::PathBuf};

fn main() {
    println!("cargo:rustc-check-cfg=cfg(ditto_53)");
    println!("cargo:rerun-if-changed=Cargo.lock");

    let lock = PathBuf::from(env::var_os("CARGO_MANIFEST_DIR").unwrap()).join("Cargo.lock");
    let lock = fs::read_to_string(lock).expect("read Cargo.lock");
    let is_v53 = lock.split("[[package]]").any(|package| {
        package.contains("name = \"dittolive-ditto\"") && package.contains("version = \"5.3.")
    });
    if is_v53 {
        println!("cargo:rustc-cfg=ditto_53");
    }
}
