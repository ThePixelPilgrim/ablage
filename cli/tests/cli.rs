mod common;
use common::Sandbox;
use std::fs;

#[test]
fn version_prints_crate_version() {
    let sb = Sandbox::new("version");
    let text = sb.ok(&["--version"]);
    assert!(text.starts_with("ablage 0.1.0"), "got {text:?}");
}

#[test]
fn post_writes_item_commits_and_pushes() {
    let sb = Sandbox::new("post");
    let attachment = sb.tmp.join("IMG_2041.jpg");
    fs::write(&attachment, b"jpeg-bytes").unwrap();

    let stdout = sb.ok(&["post", "-c", "a comment", "--text", "see https://example.com/x.", attachment.to_str().unwrap()]);
    let id = stdout.trim();
    assert_eq!(id.len(), 21, "post prints the new id, got {stdout:?}");

    let verify = sb.fresh_clone("verify");
    let dir = verify.join("items").join(&id[..4]).join(&id[4..6]).join(id);
    let json = fs::read_to_string(dir.join("item.json")).unwrap();
    assert!(json.contains("\"comment\": \"a comment\""));
    assert!(json.contains("\"url\": \"https://example.com/x\""));
    assert!(json.contains("\"source\": \"ablage-cli\""));
    assert_eq!(fs::read(dir.join("files/01-IMG_2041.jpg")).unwrap(), b"jpeg-bytes");

    let subject = common_git_log_subject(&verify);
    assert_eq!(subject, format!("ablage: {id} a comment"));
}

#[test]
fn post_refuses_an_empty_item_with_exit_2() {
    let sb = Sandbox::new("post-empty");
    let out = sb.run(&["post", "-t", "title only"]);
    assert_eq!(out.status.code(), Some(2));
    assert!(String::from_utf8_lossy(&out.stderr).contains("nothing to store"));
    assert_eq!(sb.git_clone(&["status", "--porcelain"]), "", "no stray files");
}

#[test]
fn post_without_push_leaves_the_remote_untouched() {
    let sb = Sandbox::new("post-nopush");
    let before = sb.git_remote(&["rev-parse", "main"]);
    sb.ok(&["post", "--no-push", "-c", "local only"]);
    assert_eq!(sb.git_remote(&["rev-parse", "main"]), before);
    assert_ne!(sb.git_clone(&["rev-parse", "HEAD"]), before);
}

fn common_git_log_subject(dir: &std::path::Path) -> String {
    let out = std::process::Command::new("git")
        .args(["log", "-1", "--format=%s"])
        .current_dir(dir)
        .output()
        .unwrap();
    String::from_utf8(out.stdout).unwrap().trim().to_string()
}
