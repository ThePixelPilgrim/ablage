use std::process::Command;

fn ablage() -> Command {
    Command::new(env!("CARGO_BIN_EXE_ablage"))
}

#[test]
fn version_prints_crate_version() {
    let out = ablage().arg("--version").output().unwrap();
    assert!(out.status.success());
    let text = String::from_utf8(out.stdout).unwrap();
    assert!(text.starts_with("ablage 0.1.0"), "got {text:?}");
}
