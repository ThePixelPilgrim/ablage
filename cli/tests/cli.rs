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
    let dir = sb.root().join("items").join(&id[..4]).join(&id[4..6]).join(&id);
    assert_eq!(human.lines().next().unwrap(), format!("dir: {}", dir.display()));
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

    // Cursor file is one line with the id, inside the repository.
    assert_eq!(fs::read_to_string(sb.cursor_path("kb-ingest")).unwrap(), format!("{b}\n"));
}

#[test]
fn ack_refuses_to_move_backwards_and_has_no_force_flag() {
    let sb = Sandbox::new("ack-back");
    let a = sb.ok(&["post", "--no-push", "-c", "a"]).trim().to_string();
    std::thread::sleep(std::time::Duration::from_millis(1100));
    let b = sb.ok(&["post", "--no-push", "-c", "b"]).trim().to_string();
    sb.ok(&["ack", "kb-ingest", &b]);
    assert_eq!(sb.run(&["ack", "kb-ingest", &a]).status.code(), Some(2));

    let forced = sb.run(&["ack", "kb-ingest", &a, "--force"]);
    assert!(!forced.status.success(), "--force is gone");
    assert!(
        String::from_utf8_lossy(&forced.stderr).contains("--force"),
        "clap rejects it: {}",
        String::from_utf8_lossy(&forced.stderr)
    );
    assert_eq!(fs::read_to_string(sb.cursor_path("kb-ingest")).unwrap(), format!("{b}\n"), "cursor unmoved");
}

const CONFLICT_MESSAGE: &str = "has conflicting acks: two parties used the same consumer name.";

#[test]
fn a_conflicted_cursor_is_a_usage_error_for_next_and_ack() {
    let sb = Sandbox::new("cursor-conflict");
    let a = sb.ok(&["post", "--no-push", "-c", "a"]).trim().to_string();

    for contents in [
        format!("{a}\n20260822T090000Z-aaaa\n"),
        format!("<<<<<<< HEAD\n{a}\n=======\n20260822T090000Z-aaaa\n>>>>>>> theirs\n"),
    ] {
        sb.write_cursor("kb-ingest", &contents);
        for args in [vec!["next", "kb-ingest"], vec!["ack", "kb-ingest", a.as_str()]] {
            let out = sb.run(&args);
            assert_eq!(out.status.code(), Some(2), "{args:?} on {contents:?}");
            let stderr = String::from_utf8_lossy(&out.stderr);
            assert!(stderr.contains("cursor for kb-ingest "), "{stderr}");
            assert!(stderr.contains(CONFLICT_MESSAGE), "{stderr}");
            assert!(
                stderr.contains("Give each its own consumer name, then keep the higher id in .ablage/cursors/kb-ingest."),
                "{stderr}"
            );
        }
    }
}

#[test]
fn doctor_lists_cursors_and_fails_on_a_conflicted_one() {
    let sb = Sandbox::new("doctor-cursors");
    let a = sb.ok(&["post", "--no-push", "-c", "a"]).trim().to_string();
    assert!(sb.ok(&["doctor"]).contains("ok   cursors none yet"), "no cursors yet");
    sb.ok(&["ack", "kb-ingest", &a]);
    let out = sb.ok(&["doctor"]);
    assert!(out.contains(&format!("ok   cursors kb-ingest={a}")), "{out}");

    sb.write_cursor("kb-ingest", &format!("{a}\n20260822T090000Z-aaaa\n"));
    let out = sb.run(&["doctor"]);
    assert_eq!(out.status.code(), Some(3));
    let stdout = String::from_utf8_lossy(&out.stdout);
    assert!(stdout.contains("fail cursors "), "{stdout}");
    assert!(stdout.contains(CONFLICT_MESSAGE), "{stdout}");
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
    assert_eq!(
        out,
        format!(
            "integrated 20260822T090000Z-aaaa  items/2026/08/20260822T090000Z-aaaa/\n\
             integrated 20260822T100000Z-bbbb  items/2026/08/20260822T100000Z-bbbb/\n\
             2 item(s) integrated into {}\n",
            sb.root().display()
        )
    );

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
    assert_eq!(
        sb.ok(&["pull"]),
        format!(
            "integrated 20260822T110000Z-cccc  items/2026/08/20260822T110000Z-cccc/\n\
             1 item(s) integrated into {}\n",
            sb.root().display()
        )
    );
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
    let elsewhere = sb.dir("nowhere");
    let out = sb.run_in(&elsewhere, &["doctor"]);
    assert_eq!(out.status.code(), Some(3));
    let stdout = String::from_utf8_lossy(&out.stdout);
    assert!(stdout.contains("fail repo "), "{stdout}");
    assert!(stdout.contains("not an ablage repository"), "{stdout}");
}

#[test]
fn doctor_prints_the_resolved_root() {
    let sb = Sandbox::new("doctor-root");
    let out = sb.ok(&["doctor"]);
    let root = sb.clone.canonicalize().unwrap();
    assert!(out.contains(&format!("ok   repo {}", root.display())), "{out}");
}

#[test]
fn outside_a_git_repository_is_a_usage_error() {
    let sb = Sandbox::new("discovery-nogit");
    let plain = sb.dir("plain");
    let out = sb.run_in(&plain, &["ls"]);
    assert_eq!(out.status.code(), Some(2));
    assert!(
        String::from_utf8_lossy(&out.stderr)
            .contains("not an ablage repository (run 'ablage init' here, or 'ablage clone <url>')"),
        "{}",
        String::from_utf8_lossy(&out.stderr)
    );
}

#[test]
fn an_unmarked_git_repository_is_a_usage_error() {
    let sb = Sandbox::new("discovery-unmarked");
    let plain = sb.dir("unmarked");
    std::process::Command::new("git").args(["init", "-q", "-b", "main", "."]).current_dir(&plain).output().unwrap();
    let out = sb.run_in(&plain, &["ls"]);
    assert_eq!(out.status.code(), Some(2));
    assert!(String::from_utf8_lossy(&out.stderr).contains("not an ablage repository"));
}

#[test]
fn a_marked_repository_is_found_from_a_subdirectory() {
    let sb = Sandbox::new("discovery-subdir");
    let id = sb.ok(&["post", "--no-push", "-c", "deep"]).trim().to_string();
    let sub = sb.clone.join("items").join(&id[..4]);
    let out = sb.run_in(&sub, &["ls"]);
    assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    assert_eq!(String::from_utf8_lossy(&out.stdout), format!("{id}\n"));
}

#[test]
fn init_creates_a_git_repository_and_marks_it_and_is_idempotent() {
    let sb = Sandbox::new("init");
    let dir = sb.dir("fresh");
    let out = sb.run_in(&dir, &["init"]);
    assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    let root = dir.canonicalize().unwrap();
    assert_eq!(String::from_utf8_lossy(&out.stdout), format!("initialized {}\n", root.display()));
    assert!(dir.join(".git").is_dir());
    assert_eq!(marked(&dir), "true");
    // Nothing else is created.
    assert!(!dir.join("items").exists() && !dir.join(".ablage").exists());
    // Twice is a no-op, exit 0.
    let again = sb.run_in(&dir, &["init"]);
    assert!(again.status.success());
    assert_eq!(marked(&dir), "true");
}

#[test]
fn init_inside_a_git_repository_marks_its_top_level() {
    let sb = Sandbox::new("init-subdir");
    let dir = sb.dir("existing");
    std::process::Command::new("git").args(["init", "-q", "-b", "main", "."]).current_dir(&dir).output().unwrap();
    let sub = dir.join("deep/er");
    fs::create_dir_all(&sub).unwrap();
    let out = sb.run_in(&sub, &["init"]);
    assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    let root = dir.canonicalize().unwrap();
    assert_eq!(String::from_utf8_lossy(&out.stdout), format!("initialized {}\n", root.display()));
    assert_eq!(marked(&dir), "true");
}

#[test]
fn clone_marks_the_result() {
    let sb = Sandbox::new("clone");
    let where_ = sb.dir("cloning");
    let out = sb.run_in(&where_, &["clone", sb.remote.to_str().unwrap(), "kb"]);
    assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    let root = where_.join("kb").canonicalize().unwrap();
    assert_eq!(String::from_utf8_lossy(&out.stdout), format!("initialized {}\n", root.display()));
    assert_eq!(marked(&root), "true");
    // And the CLI works in it.
    assert!(sb.run_in(&root, &["ls"]).status.success());
}

#[test]
fn clone_passes_gits_error_through() {
    let sb = Sandbox::new("clone-bad");
    let where_ = sb.dir("cloning-bad");
    let out = sb.run_in(&where_, &["clone", sb.tmp.join("no-such-repo.git").to_str().unwrap()]);
    assert_eq!(out.status.code(), Some(3));
    assert!(!String::from_utf8_lossy(&out.stderr).is_empty());
}

fn marked(dir: &std::path::Path) -> String {
    let out = std::process::Command::new("git")
        .args(["config", "--local", "--get", "ablage.initialized"])
        .current_dir(dir)
        .output()
        .unwrap();
    String::from_utf8(out.stdout).unwrap().trim().to_string()
}

/// A source ablage repository with two items: one integrated by `pull` (a pure item
/// commit) and one committed together with a note (a mixed commit).
fn import_source(sb: &Sandbox) -> (String, String) {
    let pure = "20260822T120000Z-aaaa".to_string();
    let mixed = "20260822T130000Z-bbbb".to_string();
    sb.push_orphan(&pure, "from the phone", &[("01-a.txt", b"a")]);
    sb.ok(&["pull"]);

    let dir = sb.clone.join("items/2026/08").join(&mixed);
    fs::create_dir_all(dir.join("files")).unwrap();
    fs::write(
        dir.join("item.json"),
        format!("{{\n  \"id\": \"{mixed}\",\n  \"created_at\": \"2026-08-22T13:00:00Z\",\n  \"source\": \"ablage-android\",\n  \"title\": null,\n  \"url\": null,\n  \"text\": null,\n  \"comment\": \"mixed\",\n  \"tags\": []\n}}\n"),
    )
    .unwrap();
    fs::write(dir.join("files/01-b.txt"), b"b").unwrap();
    fs::write(sb.clone.join("note.md"), "distilled knowledge\n").unwrap();
    sb.git_clone(&["add", "."]);
    sb.git_clone(&["commit", "-q", "-m", "item and note in one commit"]);
    (pure, mixed)
}

#[test]
fn import_cherry_picks_pure_item_commits_and_copies_mixed_ones() {
    let sb = Sandbox::new("import");
    let (pure, mixed) = import_source(&sb);
    let source = sb.clone.to_str().unwrap().to_string();

    let target = sb.init_repo("target");
    sb.git_in(&target, &["commit", "-q", "--allow-empty", "-m", "base"]);

    let out = sb.run_in(&target, &["import", &source]);
    assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    assert_eq!(
        String::from_utf8_lossy(&out.stdout),
        format!(
            "imported {pure}  items/2026/08/{pure}/\n\
             imported {mixed}  items/2026/08/{mixed}/\n\
             2 item(s) imported from {source}\n"
        )
    );

    // Both item directories arrived, with their files.
    assert!(target.join("items/2026/08").join(&pure).join("item.json").is_file());
    assert_eq!(fs::read(target.join("items/2026/08").join(&pure).join("files/01-a.txt")).unwrap(), b"a");
    assert_eq!(fs::read(target.join("items/2026/08").join(&mixed).join("files/01-b.txt")).unwrap(), b"b");
    // Nothing outside items/ came along.
    assert!(!target.join("note.md").exists());

    // The pure commit keeps its subject; the mixed one is copied under a new subject.
    let log = sb.git_in(&target, &["log", "--format=%s"]);
    assert_eq!(
        log,
        format!("ablage: import {mixed}\nablage: {pure} from the phone\nbase")
    );
    assert_eq!(sb.git_in(&target, &["status", "--porcelain"]), "");

    // Idempotent, and it never pushes (the target has no remote at all).
    let again = sb.run_in(&target, &["import", &source]);
    assert!(again.status.success(), "{}", String::from_utf8_lossy(&again.stderr));
    assert_eq!(String::from_utf8_lossy(&again.stdout), "nothing to import\n");

    // A dirty working tree is refused before anything happens.
    fs::write(target.join("draft.md"), "wip\n").unwrap();
    let dirty = sb.run_in(&target, &["import", &source]);
    assert_eq!(dirty.status.code(), Some(2));
    assert!(String::from_utf8_lossy(&dirty.stderr).contains("uncommitted"), "{}", String::from_utf8_lossy(&dirty.stderr));
}

#[test]
fn import_into_a_repository_fresh_from_init_creates_a_root_commit() {
    let sb = Sandbox::new("import-unborn");
    let (pure, mixed) = import_source(&sb);
    let source = sb.clone.to_str().unwrap().to_string();

    let target = sb.init_repo("fresh-target");
    let out = sb.run_in(&target, &["import", &source]);
    assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));

    let log = sb.git_in(&target, &["log", "--format=%s"]);
    assert_eq!(
        log,
        format!("ablage: import {mixed}\nablage: {pure} from the phone\nablage: init")
    );
    assert_eq!(sb.run_in(&target, &["ls"]).stdout, format!("{pure}\n{mixed}\n").into_bytes());
}

#[test]
fn init_creates_the_repository_on_main() {
    let sb = Sandbox::new("init-branch");
    let dir = sb.dir("branch");
    let out = sb.run_in(&dir, &["init"]);
    assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    assert_eq!(sb.git_in(&dir, &["symbolic-ref", "HEAD"]), "refs/heads/main");
}

#[test]
fn clone_without_a_dir_uses_gits_default_directory() {
    let sb = Sandbox::new("clone-default");
    let here = sb.dir("standing");
    // An unrelated repository the user happens to be standing in.
    sb.git_in(&here, &["init", "-q", "-b", "main", "."]);
    // A url whose last component is `.git`: git clones into `seed`, not into the cwd.
    let url = sb.tmp.join("seed/.git");
    let out = sb.run_in(&here, &["clone", url.to_str().unwrap()]);
    assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    let root = here.join("seed").canonicalize().unwrap();
    assert_eq!(String::from_utf8_lossy(&out.stdout), format!("initialized {}\n", root.display()));
    assert_eq!(marked(&root), "true");
    assert_eq!(marked(&here), "", "the surrounding repository must not be marked");
}

#[test]
fn an_empty_cursor_file_means_nothing_acked() {
    let sb = Sandbox::new("cursor-empty");
    let a = sb.ok(&["post", "--no-push", "-c", "a"]).trim().to_string();
    for contents in ["", "\n", "  \n\n"] {
        sb.write_cursor("kb-ingest", contents);
        assert_eq!(sb.ok(&["next", "kb-ingest"]).trim(), a, "on {contents:?}");
        let doc = sb.ok(&["doctor"]);
        assert!(doc.contains("ok   cursors none yet"), "{doc}");
    }
    sb.ok(&["ack", "kb-ingest", &a]);
    assert_eq!(fs::read_to_string(sb.cursor_path("kb-ingest")).unwrap(), format!("{a}\n"));
}

#[test]
fn a_cursor_file_does_not_block_import() {
    let sb = Sandbox::new("import-cursor");
    let (pure, _mixed) = import_source(&sb);
    let source = sb.clone.to_str().unwrap().to_string();
    let target = sb.init_repo("cursor-target");

    let out = sb.run_in(&target, &["import", &source]);
    assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    let ack = sb.run_in(&target, &["ack", "kb-ingest", &pure]);
    assert!(ack.status.success(), "{}", String::from_utf8_lossy(&ack.stderr));

    // The cursor is written but never committed; it must not deadlock import.
    let again = sb.run_in(&target, &["import", &source]);
    assert!(again.status.success(), "{}", String::from_utf8_lossy(&again.stderr));
    assert_eq!(String::from_utf8_lossy(&again.stdout), "nothing to import\n");
}

#[test]
fn import_prints_each_item_as_it_lands_and_names_an_interrupted_cherry_pick() {
    let sb = Sandbox::new("import-partial");
    let first = "20260822T110000Z-cccc";
    let second = "20260822T120000Z-aaaa";
    sb.push_orphan(first, "first", &[("01-c.txt", b"c")]);
    sb.push_orphan(second, "second", &[("01-a.txt", b"a")]);
    sb.ok(&["pull"]);
    let source = sb.clone.to_str().unwrap().to_string();

    let target = sb.init_repo("partial-target");
    // A file of the second item is already on HEAD with different content, so its
    // cherry-pick conflicts — after the first item has already been committed.
    let dir = target.join("items/2026/08").join(second).join("files");
    fs::create_dir_all(&dir).unwrap();
    fs::write(dir.join("01-a.txt"), b"different\n").unwrap();
    sb.git_in(&target, &["add", "."]);
    sb.git_in(&target, &["commit", "-q", "-m", "base"]);

    let out = sb.run_in(&target, &["import", &source]);
    assert_eq!(out.status.code(), Some(3));
    let stdout = String::from_utf8_lossy(&out.stdout);
    assert!(
        stdout.contains(&format!("imported {first}  items/2026/08/{first}/")),
        "the item that did land is reported: {stdout}"
    );

    // The next run names the cherry-pick, not "uncommitted changes".
    let again = sb.run_in(&target, &["import", &source]);
    assert_eq!(again.status.code(), Some(2));
    let stderr = String::from_utf8_lossy(&again.stderr);
    assert!(stderr.contains("git cherry-pick --abort"), "{stderr}");
}

#[test]
fn import_skips_an_item_stored_under_a_mismatched_shard() {
    let sb = Sandbox::new("import-shard");
    let src = sb.dir("shard-src");
    sb.git_in(&src, &["init", "-q", "-b", "main", "."]);
    let good = "20260822T090000Z-abcd";
    let bad = "20260822T090000Z-badd";
    for (shard, id) in [("2026/08", good), ("2025/01", bad)] {
        let dir = src.join("items").join(shard).join(id);
        fs::create_dir_all(&dir).unwrap();
        fs::write(dir.join("item.json"), format!("{{\"id\": \"{id}\"}}\n")).unwrap();
    }
    sb.git_in(&src, &["add", "."]);
    sb.git_in(&src, &["commit", "-q", "-m", "two items, one misfiled"]);

    let target = sb.init_repo("shard-target");
    let out = sb.run_in(&target, &["import", src.to_str().unwrap()]);
    assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    let stdout = String::from_utf8_lossy(&out.stdout);
    assert!(stdout.contains(&format!("imported {good}")), "{stdout}");
    assert!(!stdout.contains(bad), "{stdout}");
    assert!(target.join("items/2026/08").join(good).join("item.json").is_file());
}

#[test]
fn import_resolves_a_relative_source_against_the_current_directory() {
    let sb = Sandbox::new("import-relative");
    import_source(&sb);
    let target = sb.init_repo("relative-target");
    let sub = target.join("deep/er");
    fs::create_dir_all(&sub).unwrap();

    // `../clone` from the repository root would be the source repository; from the
    // directory the user is standing in it is nothing at all.
    let out = sb.run_in(&sub, &["import", "../clone"]);
    assert_eq!(out.status.code(), Some(3), "stdout: {}", String::from_utf8_lossy(&out.stdout));
    assert!(!target.join("items").exists(), "nothing was imported from a path the user did not name");
}

#[test]
fn a_failed_import_leaves_a_fresh_repository_untouched() {
    let sb = Sandbox::new("import-nosource");
    let target = sb.init_repo("nosource-target");
    let out = sb.run_in(&target, &["import", sb.tmp.join("no-such-source").to_str().unwrap()]);
    assert_eq!(out.status.code(), Some(3));
    let head = std::process::Command::new("git")
        .args(["rev-parse", "--verify", "HEAD"])
        .current_dir(&target)
        .output()
        .unwrap();
    assert!(!head.status.success(), "no commit may be written when the source cannot be fetched");
}
