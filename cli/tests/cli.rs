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

#[test]
fn ls_lists_ids_in_order_and_after_filters() {
    let sb = Sandbox::new("ls");
    let a = sb.ok(&["post", "--no-push", "-c", "first"]).trim().to_string();
    std::thread::sleep(std::time::Duration::from_millis(1100)); // ids have second precision
    let b = sb.ok(&["post", "--no-push", "-c", "second"]).trim().to_string();
    assert!(a < b);

    assert_eq!(sb.ok(&["ls"]), format!("{a}\n{b}\n"));
    assert_eq!(sb.ok(&["ls", "--after", &a]), format!("{b}\n"));
    assert_eq!(sb.ok(&["ls", "--after", &b]), "");

    let json = sb.ok(&["ls", "--json"]);
    let lines: Vec<&str> = json.lines().collect();
    assert_eq!(lines.len(), 2);
    let first: serde_json::Value = serde_json::from_str(lines[0]).unwrap();
    assert_eq!(first["id"], a);
    assert_eq!(first["comment"], "first");
}

#[test]
fn show_prints_item_and_files_with_size_and_blob() {
    let sb = Sandbox::new("show");
    let f = sb.tmp.join("note.txt");
    fs::write(&f, b"hello\n").unwrap();
    let id = sb.ok(&["post", "--no-push", "-c", "c", f.to_str().unwrap()]).trim().to_string();

    let human = sb.ok(&["show", &id]);
    assert!(human.contains("\"comment\": \"c\""));
    assert!(human.contains("01-note.txt"));
    assert!(human.contains("6 B"));

    let json: serde_json::Value = serde_json::from_str(&sb.ok(&["show", &id, "--json"])).unwrap();
    assert_eq!(json["item"]["id"], id);
    assert_eq!(json["files"][0]["name"], "01-note.txt");
    assert_eq!(json["files"][0]["size"], 6);
    // `git hash-object` of "hello\n" is a well-known sha
    assert_eq!(json["files"][0]["blob"], "ce013625030ba8dba906f756967f9e9ca394464a");
    let path = json["files"][0]["path"].as_str().unwrap();
    assert!(std::path::Path::new(path).is_absolute() && path.ends_with("01-note.txt"));
    assert!(json["dir"].as_str().unwrap().ends_with(&id));
}

#[test]
fn show_unknown_id_exits_1() {
    let sb = Sandbox::new("show-missing");
    let out = sb.run(&["show", "20260101T000000Z-0000"]);
    assert_eq!(out.status.code(), Some(1));
}
