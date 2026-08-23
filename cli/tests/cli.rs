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

#[test]
fn next_and_ack_walk_the_queue_per_consumer() {
    let sb = Sandbox::new("next");
    let a = sb.ok(&["post", "--no-push", "-c", "a"]).trim().to_string();
    std::thread::sleep(std::time::Duration::from_millis(1100));
    let b = sb.ok(&["post", "--no-push", "-c", "b"]).trim().to_string();

    assert_eq!(sb.ok(&["next", "kb-ingest"]).trim(), a);
    assert_eq!(sb.ok(&["next", "kb-ingest"]).trim(), a, "next is idempotent until ack");
    sb.ok(&["ack", "kb-ingest", &a]);
    assert_eq!(sb.ok(&["next", "kb-ingest"]).trim(), b);
    sb.ok(&["ack", "kb-ingest", &b]);

    let drained = sb.run(&["next", "kb-ingest"]);
    assert_eq!(drained.status.code(), Some(1));
    assert_eq!(String::from_utf8_lossy(&drained.stdout), "");

    // A second consumer is unaffected.
    assert_eq!(sb.ok(&["next", "backup"]).trim(), a);

    // --json yields the item.
    let json: serde_json::Value = serde_json::from_str(&sb.ok(&["next", "backup", "--json"])).unwrap();
    assert_eq!(json["comment"], "a");

    // Cursor file is one line with the id, where ABLAGE_STATE_DIR points.
    assert_eq!(fs::read_to_string(sb.state.join("kb-ingest")).unwrap(), format!("{b}\n"));
}

#[test]
fn ack_refuses_to_move_backwards_unless_forced() {
    let sb = Sandbox::new("ack-back");
    let a = sb.ok(&["post", "--no-push", "-c", "a"]).trim().to_string();
    std::thread::sleep(std::time::Duration::from_millis(1100));
    let b = sb.ok(&["post", "--no-push", "-c", "b"]).trim().to_string();
    sb.ok(&["ack", "kb-ingest", &b]);
    assert_eq!(sb.run(&["ack", "kb-ingest", &a]).status.code(), Some(2));
    sb.ok(&["ack", "kb-ingest", &a, "--force"]);
    assert_eq!(sb.ok(&["next", "kb-ingest"]).trim(), b);
}

#[test]
fn ack_of_unknown_item_exits_1_and_bad_consumer_name_exits_2() {
    let sb = Sandbox::new("ack-bad");
    assert_eq!(sb.run(&["ack", "kb-ingest", "20260101T000000Z-0000"]).status.code(), Some(1));
    assert_eq!(sb.run(&["next", "../etc"]).status.code(), Some(2));
}

#[test]
fn pull_integrates_inbox_branches_in_id_order_and_deletes_them() {
    let sb = Sandbox::new("pull");
    sb.push_orphan("20260822T100000Z-bbbb", "second", &[("01-b.txt", b"b")]);
    sb.push_orphan("20260822T090000Z-aaaa", "first", &[]);
    assert_eq!(sb.remote_branches().len(), 3);

    let out = sb.ok(&["pull"]);
    assert_eq!(out, "integrated 20260822T090000Z-aaaa\nintegrated 20260822T100000Z-bbbb\n");

    assert_eq!(sb.remote_branches(), vec!["main".to_string()]);
    assert_eq!(sb.ok(&["ls"]), "20260822T090000Z-aaaa\n20260822T100000Z-bbbb\n");

    // Linear history, one commit per item, messages preserved, pushed to the remote.
    let log = sb.git_remote(&["log", "--format=%s", "main"]);
    assert_eq!(log, "ablage: 20260822T100000Z-bbbb second\nablage: 20260822T090000Z-aaaa first\ninit");
    assert_eq!(sb.git_remote(&["rev-list", "--count", "--merges", "main"]), "0");

    // Idempotent.
    assert_eq!(sb.ok(&["pull"]), "up to date\n");
}

#[test]
fn pull_survives_a_concurrent_integration_from_another_machine() {
    let sb = Sandbox::new("pull-race");
    sb.push_orphan("20260822T110000Z-cccc", "c", &[]);
    // Another machine integrates the same branch first but does not delete it.
    let other = sb.fresh_clone("other");
    let git_other = |args: &[&str]| {
        let out = std::process::Command::new("git").args(args).current_dir(&other)
            .env("GIT_AUTHOR_NAME", "O").env("GIT_AUTHOR_EMAIL", "o@x")
            .env("GIT_COMMITTER_NAME", "O").env("GIT_COMMITTER_EMAIL", "o@x")
            .output().unwrap();
        assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    };
    git_other(&["fetch", "-q", "origin", "+refs/heads/inbox/*:refs/remotes/origin/inbox/*"]);
    git_other(&["cherry-pick", "origin/inbox/20260822T110000Z-cccc"]);
    git_other(&["push", "-q", "origin", "main"]);

    // Our clone is now behind, and the branch still exists: pull must end with one commit for the item.
    assert_eq!(sb.ok(&["pull"]), "integrated 20260822T110000Z-cccc\n");
    assert_eq!(sb.remote_branches(), vec!["main".to_string()]);
    assert_eq!(sb.git_remote(&["rev-list", "--count", "main"]), "2");
}

#[test]
fn pull_ignores_inbox_refs_that_are_not_item_ids() {
    let sb = Sandbox::new("pull-junk");
    sb.git_clone(&["push", "-q", "origin", "main:refs/heads/inbox/not-an-id"]);
    let out = sb.run(&["pull"]);
    assert!(out.status.success());
    assert!(String::from_utf8_lossy(&out.stderr).contains("not-an-id"));
    assert!(sb.remote_branches().contains(&"inbox/not-an-id".to_string()), "junk is left alone");
}

#[test]
fn doctor_reports_green_on_a_healthy_setup() {
    let sb = Sandbox::new("doctor");
    sb.push_orphan("20260822T120000Z-dddd", "pending", &[]);
    let out = sb.ok(&["doctor"]);
    assert!(out.contains("ok   git "), "{out}");
    assert!(out.contains("ok   repo "), "{out}");
    assert!(out.contains("ok   remote "), "{out}");
    assert!(out.contains("warn inbox 1 branch(es) not yet integrated"), "{out}");
    assert!(out.contains("ok   cursors "), "{out}");
}

#[test]
fn doctor_fails_without_a_repo() {
    let sb = Sandbox::new("doctor-norepo");
    let out = sb.ablage().env("ABLAGE_DIR", sb.tmp.join("nowhere")).arg("doctor").output().unwrap();
    assert_eq!(out.status.code(), Some(3));
    assert!(String::from_utf8_lossy(&out.stdout).contains("fail repo "));
}
